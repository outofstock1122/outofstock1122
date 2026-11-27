package am.myfinance.backup

import am.myfinance.data.db.AiFindingEntity
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.AppSettingEntity
import am.myfinance.data.db.BudgetEntity
import am.myfinance.data.db.CategorizationRuleEntity
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.CurrencyRateEntity
import am.myfinance.data.db.ExpenseGroupEntity
import am.myfinance.data.db.LinkedTransferEntity
import am.myfinance.data.db.MerchantEntity
import am.myfinance.data.db.NotificationSourceEntity
import am.myfinance.data.db.ParserTemplateEntity
import am.myfinance.data.db.PaymentCardEntity
import am.myfinance.data.db.RawNotificationEntity
import am.myfinance.data.db.RecurringPaymentEntity
import am.myfinance.data.db.SubcategoryEntity
import am.myfinance.data.db.TransactionAuditLogEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.data.repo.Clock
import am.myfinance.security.PasswordCrypto
import androidx.room.withTransaction
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Everything the user owns. Raw notifications are included so original evidence survives migration. */
@Serializable
data class BackupPayload(
    val transactions: List<TransactionEntity>,
    val rawNotifications: List<RawNotificationEntity>,
    val sources: List<NotificationSourceEntity>,
    val categories: List<CategoryEntity>,
    val subcategories: List<SubcategoryEntity>,
    val merchants: List<MerchantEntity>,
    val cards: List<PaymentCardEntity>,
    val groups: List<ExpenseGroupEntity>,
    val budgets: List<BudgetEntity>,
    val recurring: List<RecurringPaymentEntity>,
    val rules: List<CategorizationRuleEntity>,
    val settings: List<AppSettingEntity>,
    val auditLog: List<TransactionAuditLogEntity>,
    val rates: List<CurrencyRateEntity>,
    val transfers: List<LinkedTransferEntity>,
    val parserTemplates: List<ParserTemplateEntity>,
    val aiFindings: List<AiFindingEntity> = emptyList(),
)

@Serializable
data class BackupHeader(
    val format: String = FORMAT,
    val formatVersion: Int = 1,
    val schemaVersion: Int,
    val createdAt: Long,
    val appVersion: String,
    val encrypted: Boolean,
    val salt: String? = null,
    val iv: String? = null,
    val iterations: Int? = null,
    /** SHA-256 of the (compressed, unencrypted) payload — detects truncated/corrupted files. */
    val sha256: String,
    val transactionCount: Int,
) { companion object { const val FORMAT = "myfinance-backup" } }

data class BackupSummary(val header: BackupHeader, val payload: BackupPayload)

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * File layout: "MFBK1\n" + header JSON + "\n" + payload bytes (gzip JSON, AES-GCM encrypted when a password is set).
 * The header is authenticated as AAD, so it can't be tampered with in encrypted backups.
 */
@Singleton
class BackupManager @Inject constructor(private val db: AppDatabase, private val clock: Clock) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Settings that must not travel to another device. */
    private val deviceLocalSettings = setOf("listener.lastConnected", "listener.lastEvent", "backup.treeUri", "ai.usage")

    suspend fun snapshot(): BackupPayload = db.withTransaction {
        BackupPayload(
            db.transactions().all(), db.notifications().all(), db.sources().all(), db.categories().all(), db.categories().allSubs(),
            db.merchants().all(), db.cards().all(), db.groups().all(), db.budgets().all(), db.recurring().all(), db.rules().all(),
            db.settings().all().filter { it.key !in deviceLocalSettings }, db.auditLog().all(), db.rates().all(), db.transfers().all(),
            db.parserTemplates().all(),
        )
    }

    suspend fun write(out: OutputStream, password: CharArray?, appVersion: String) {
        val payload = snapshot()
        val raw = ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(json.encodeToString(BackupPayload.serializer(), payload).toByteArray()) } }.toByteArray()
        val sha = sha256(raw)
        var header = BackupHeader(schemaVersion = AppDatabase.VERSION, createdAt = clock.now(), appVersion = appVersion, encrypted = password != null, sha256 = sha, transactionCount = payload.transactions.size)
        val body: ByteArray
        if (password != null) {
            // Header (without crypto params) is bound as AAD.
            val aad = json.encodeToString(BackupHeader.serializer(), header).toByteArray()
            val sealed = PasswordCrypto.encrypt(raw, password, aad)
            header = header.copy(salt = b64(sealed.salt), iv = b64(sealed.iv), iterations = sealed.iterations)
            body = sealed.ciphertext
        } else body = raw
        out.write(MAGIC)
        out.write(json.encodeToString(BackupHeader.serializer(), header).toByteArray())
        out.write('\n'.code)
        out.write(body)
        out.flush()
    }

    /** Writes to [target] atomically: temp file → verify → rename. An interrupted backup never replaces a good one. */
    suspend fun writeFile(target: File, password: CharArray?, appVersion: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            tmp.outputStream().use { write(it, password, appVersion) }
            tmp.inputStream().use { read(it, password) } // verify readable & checksum
            if (!tmp.renameTo(target)) throw BackupException("Could not finalize backup file")
        } finally {
            tmp.delete()
        }
    }

    fun readHeader(input: InputStream): BackupHeader = parse(input.readBytes()).first

    fun read(input: InputStream, password: CharArray?): BackupSummary {
        val (header, body) = parse(input.readBytes())
        if (header.schemaVersion > AppDatabase.VERSION) throw BackupException("Backup was made by a newer app version — please update MyFinance first")
        val raw = if (header.encrypted) {
            password ?: throw BackupException("This backup is encrypted — enter its password")
            val aad = json.encodeToString(BackupHeader.serializer(), header.copy(salt = null, iv = null, iterations = null)).toByteArray()
            try {
                PasswordCrypto.decrypt(PasswordCrypto.Sealed(unb64(header.salt!!), unb64(header.iv!!), header.iterations!!, body), password, aad)
            } catch (e: PasswordCrypto.WrongPasswordException) { throw BackupException("Wrong password or damaged backup", e) }
        } else body
        if (sha256(raw) != header.sha256) throw BackupException("Backup file is damaged (checksum mismatch)")
        val text = GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }.toString(Charsets.UTF_8)
        val payload = try { json.decodeFromString(BackupPayload.serializer(), text) } catch (e: Exception) { throw BackupException("Backup content is invalid", e) }
        return BackupSummary(header, payload)
    }

    /**
     * Replaces ALL data with the backup in one transaction (all-or-nothing). The caller must have obtained explicit
     * confirmation and should take a safety backup first ([write] to the safety location).
     */
    suspend fun restoreReplacingAll(p: BackupPayload) {
        db.withTransaction {
            val w = db.openHelper.writableDatabase
            for (table in listOf(
                "linked_transfers", "ai_findings", "ai_audit_runs", "ai_audit_state", "ai_cache", "raw_notifications", "transaction_audit_log",
                "transactions", "budgets", "categorization_rules", "recurring_payments", "subcategories", "merchants", "categories",
                "payment_cards", "expense_groups", "currency_rates", "parser_templates", "notification_sources",
            )) w.execSQL("DELETE FROM $table")
            val keepLocal = db.settings().all().filter { it.key in deviceLocalSettings }
            w.execSQL("DELETE FROM app_settings")
            p.groups.forEach { db.groups().insert(it) }
            p.categories.forEach { db.categories().insert(it) }
            p.subcategories.forEach { db.categories().insertSub(it) }
            p.merchants.forEach { db.merchants().insert(it) }
            p.cards.forEach { db.cards().insert(it) }
            db.transactions().insertAll(p.transactions)
            db.notifications().insertAll(p.rawNotifications)
            p.sources.forEach { db.sources().upsert(it) }
            p.budgets.forEach { db.budgets().insert(it) }
            p.recurring.forEach { db.recurring().upsert(it) }
            p.rules.forEach { db.rules().insert(it) }
            (p.settings + keepLocal).forEach { db.settings().put(it) }
            p.auditLog.forEach { db.auditLog().insert(it) }
            p.rates.forEach { db.rates().upsert(it) }
            p.transfers.forEach { db.transfers().insert(it) }
            p.parserTemplates.forEach { db.parserTemplates().upsert(it) }
        }
    }

    private fun parse(bytes: ByteArray): Pair<BackupHeader, ByteArray> {
        if (bytes.size < MAGIC.size || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw BackupException("Not a MyFinance backup file")
        val nl = (MAGIC.size until bytes.size).firstOrNull { bytes[it] == '\n'.code.toByte() } ?: throw BackupException("Backup header missing")
        val header = try { json.decodeFromString(BackupHeader.serializer(), String(bytes, MAGIC.size, nl - MAGIC.size, Charsets.UTF_8)) } catch (e: Exception) { throw BackupException("Backup header invalid", e) }
        if (header.format != BackupHeader.FORMAT) throw BackupException("Unknown backup format")
        return header to bytes.copyOfRange(nl + 1, bytes.size)
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)

    companion object { val MAGIC = "MFBK1\n".toByteArray() }
}
