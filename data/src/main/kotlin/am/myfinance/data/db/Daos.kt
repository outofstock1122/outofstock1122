package am.myfinance.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** Row for transaction lists (joined display data). */
data class TransactionRow(
    val id: Long,
    val amountMinor: Long,
    val currency: String,
    val primaryAmountMinor: Long?,
    val merchantRaw: String?,
    val merchantDisplay: String?,
    val description: String?,
    val occurredAt: Long,
    val categoryId: Long?,
    val categoryName: String?,
    val categoryColor: Long?,
    val categoryIcon: String?,
    val categoryKey: String?,
    val categoryRenamed: Boolean?,
    val cardName: String?,
    val cardSuffix: String?,
    val type: String,
    val direction: String,
    val status: String,
    val accountingKind: String,
    val dedupStatus: String,
    val excluded: Boolean,
    val incomplete: Boolean,
    val notes: String?,
    val sourceCount: Int,
)

data class KindSum(val accountingKind: String, val total: Long?, val cnt: Int)
data class KeySum(val key: Long?, val total: Long, val cnt: Int)
data class TextKeySum(val key: String?, val label: String?, val total: Long, val cnt: Int)
data class DaySum(val day: Long, val expense: Long, val income: Long, val cnt: Int)

const val NET_EXPENSE = "SUM(CASE accountingKind WHEN 'EXPENSE' THEN primaryAmountMinor WHEN 'EXPENSE_REDUCTION' THEN -primaryAmountMinor ELSE 0 END)"
const val COUNTED = "accountingKind IN ('EXPENSE','EXPENSE_REDUCTION') AND primaryAmountMinor IS NOT NULL"
const val ROW_SELECT = """
    SELECT t.id, t.amountMinor, t.currency, t.primaryAmountMinor, t.merchantRaw,
           COALESCE(m.displayName, m.originalName) AS merchantDisplay, t.description, t.occurredAt,
           t.categoryId, c.name AS categoryName, c.colorArgb AS categoryColor, c.iconKey AS categoryIcon, c.systemKey AS categoryKey, c.renamed AS categoryRenamed,
           pc.name AS cardName, t.cardSuffix, t.type, t.direction, t.status, t.accountingKind, t.dedupStatus,
           t.excluded, t.incomplete, t.notes,
           (SELECT COUNT(*) FROM raw_notifications r WHERE r.transactionId = t.id) AS sourceCount
    FROM transactions t
    LEFT JOIN categories c ON c.id = t.categoryId
    LEFT JOIN merchants m ON m.id = t.merchantId
    LEFT JOIN payment_cards pc ON pc.id = t.cardId
"""

@Dao
interface TransactionDao {
    @Insert suspend fun insert(t: TransactionEntity): Long
    @Update suspend fun update(t: TransactionEntity)
    @Query("DELETE FROM transactions WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM transactions WHERE id = :id") suspend fun get(id: Long): TransactionEntity?
    @Query("SELECT * FROM transactions WHERE id = :id") fun observe(id: Long): Flow<TransactionEntity?>
    @Query("SELECT * FROM transactions WHERE id IN (:ids)") suspend fun getMany(ids: List<Long>): List<TransactionEntity>
    @Query("SELECT COUNT(*) FROM transactions") suspend fun count(): Int

    @RawQuery(observedEntities = [TransactionEntity::class, CategoryEntity::class, MerchantEntity::class, PaymentCardEntity::class, RawNotificationEntity::class])
    fun paging(query: SupportSQLiteQuery): PagingSource<Int, TransactionRow>

    @RawQuery(observedEntities = [TransactionEntity::class, CategoryEntity::class, MerchantEntity::class, PaymentCardEntity::class, RawNotificationEntity::class])
    fun observeRows(query: SupportSQLiteQuery): Flow<List<TransactionRow>>

    @RawQuery suspend fun rows(query: SupportSQLiteQuery): List<TransactionRow>

    // ---- reconciliation candidate lookups (indexed on amountMinor,currency,occurredAt)
    @Query("SELECT * FROM transactions WHERE amountMinor = :amount AND currency = :currency AND occurredAt BETWEEN :from AND :to ORDER BY occurredAt DESC LIMIT 50")
    suspend fun sameAmountBetween(amount: Long, currency: String, from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE currency = :currency AND amountMinor >= :minAmount AND type = 'EXPENSE' AND direction = 'DEBIT' AND occurredAt BETWEEN :from AND :to AND status NOT IN ('DECLINED','CANCELLED','REVERSED') ORDER BY occurredAt DESC LIMIT 300")
    suspend fun refundCandidates(currency: String, minAmount: Long, from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT COALESCE(SUM(amountMinor),0) FROM transactions WHERE refundOfId = :originalId AND status NOT IN ('DECLINED','CANCELLED','REVERSED') AND excluded = 0")
    suspend fun refundedSum(originalId: Long): Long

    @Query("SELECT * FROM transactions WHERE refundOfId = :originalId") suspend fun refundsOf(originalId: Long): List<TransactionEntity>
    @Query("SELECT * FROM transactions WHERE currency = :currency AND primaryAmountMinor IS NULL") suspend fun unconverted(currency: String): List<TransactionEntity>
    @Query("SELECT * FROM transactions WHERE currency = :currency") suspend fun allInCurrency(currency: String): List<TransactionEntity>
    @Query("SELECT DISTINCT currency FROM transactions") suspend fun currencies(): List<String>

    @Query("SELECT * FROM transactions WHERE merchantKey = :key AND merchantKey != '' ORDER BY occurredAt DESC LIMIT 2000")
    suspend fun byMerchantKey(key: String): List<TransactionEntity>

    @Query("SELECT categoryId AS `key`, COUNT(*) AS total, COUNT(*) AS cnt FROM transactions WHERE merchantKey = :key AND categorySource = 'MANUAL' AND categoryId IS NOT NULL GROUP BY categoryId")
    suspend fun manualHistory(key: String): List<KeySum>

    @Query("SELECT * FROM transactions WHERE occurredAt BETWEEN :from AND :to ORDER BY occurredAt")
    suspend fun between(from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE updatedAt > :since OR id IN (:extra) ORDER BY occurredAt DESC LIMIT :limit")
    suspend fun changedSince(since: Long, extra: List<Long>, limit: Int): List<TransactionEntity>

    // ---- statistics (amounts in primary currency, net of refunds)
    @Query("SELECT accountingKind, SUM(primaryAmountMinor) AS total, COUNT(*) AS cnt FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND primaryAmountMinor IS NOT NULL GROUP BY accountingKind")
    suspend fun sumsByKind(from: Long, to: Long): List<KindSum>

    @Query("SELECT accountingKind, SUM(primaryAmountMinor) AS total, COUNT(*) AS cnt FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND primaryAmountMinor IS NOT NULL GROUP BY accountingKind")
    fun observeSumsByKind(from: Long, to: Long): Flow<List<KindSum>>

    @Query("SELECT COUNT(*) FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND accountingKind != 'NONE' AND primaryAmountMinor IS NULL")
    fun observeUnconvertedCount(from: Long, to: Long): Flow<Int>

    @Query("SELECT categoryId AS `key`, $NET_EXPENSE AS total, COUNT(*) AS cnt FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND $COUNTED GROUP BY categoryId ORDER BY total DESC")
    suspend fun expenseByCategory(from: Long, to: Long): List<KeySum>

    @Query("SELECT expenseGroupId AS `key`, $NET_EXPENSE AS total, COUNT(*) AS cnt FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND $COUNTED GROUP BY expenseGroupId ORDER BY total DESC")
    suspend fun expenseByGroup(from: Long, to: Long): List<KeySum>

    @Query("SELECT cardId AS `key`, $NET_EXPENSE AS total, COUNT(*) AS cnt FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND $COUNTED GROUP BY cardId ORDER BY total DESC")
    suspend fun expenseByCard(from: Long, to: Long): List<KeySum>

    @Query("""SELECT t.merchantKey AS `key`, COALESCE(MAX(m.displayName), MAX(m.originalName), MAX(t.merchantRaw)) AS label, ${NET_EXPENSE} AS total, COUNT(*) AS cnt
              FROM transactions t LEFT JOIN merchants m ON m.id = t.merchantId
              WHERE t.occurredAt >= :from AND t.occurredAt < :to AND t.$COUNTED AND t.merchantKey != ''
              GROUP BY t.merchantKey ORDER BY total DESC LIMIT :limit""")
    suspend fun expenseByMerchant(from: Long, to: Long, limit: Int): List<TextKeySum>

    @Query("SELECT categoryId AS `key`, $NET_EXPENSE AS total, COUNT(*) AS cnt FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND $COUNTED AND (:categoryId IS NULL OR categoryId = :categoryId) AND (:groupId IS NULL OR expenseGroupId = :groupId)")
    suspend fun expenseFiltered(from: Long, to: Long, categoryId: Long?, groupId: Long?): KeySum?

    /** Daily buckets; [offsetMs] = zone offset (exact for Asia/Yerevan, which has no DST). */
    @Query("""SELECT (occurredAt + :offsetMs) / 86400000 AS day,
              SUM(CASE accountingKind WHEN 'EXPENSE' THEN primaryAmountMinor WHEN 'EXPENSE_REDUCTION' THEN -primaryAmountMinor ELSE 0 END) AS expense,
              SUM(CASE accountingKind WHEN 'INCOME' THEN primaryAmountMinor ELSE 0 END) AS income,
              SUM(CASE WHEN accountingKind != 'NONE' THEN 1 ELSE 0 END) AS cnt
              FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND primaryAmountMinor IS NOT NULL
              GROUP BY day ORDER BY day""")
    suspend fun daily(from: Long, to: Long, offsetMs: Long): List<DaySum>

    @Query("""SELECT (occurredAt + :offsetMs) / 86400000 AS day,
              SUM(CASE accountingKind WHEN 'EXPENSE' THEN primaryAmountMinor WHEN 'EXPENSE_REDUCTION' THEN -primaryAmountMinor ELSE 0 END) AS expense,
              SUM(CASE accountingKind WHEN 'INCOME' THEN primaryAmountMinor ELSE 0 END) AS income,
              SUM(CASE WHEN accountingKind != 'NONE' THEN 1 ELSE 0 END) AS cnt
              FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND primaryAmountMinor IS NOT NULL
              GROUP BY day ORDER BY day""")
    fun observeDaily(from: Long, to: Long, offsetMs: Long): Flow<List<DaySum>>

    @Query("SELECT * FROM transactions WHERE occurredAt >= :from AND occurredAt < :to AND $COUNTED AND accountingKind = 'EXPENSE' ORDER BY primaryAmountMinor DESC LIMIT :limit")
    suspend fun largestExpenses(from: Long, to: Long, limit: Int): List<TransactionEntity>

    // ---- data quality
    @Query("SELECT COUNT(*) FROM transactions WHERE categoryId IS NULL AND accountingKind IN ('EXPENSE') AND excluded = 0")
    fun observeUncategorizedCount(): Flow<Int>

    @Query("SELECT MIN(occurredAt) FROM transactions")
    suspend fun firstOccurredAt(): Long?
    @Query("SELECT COUNT(*) FROM transactions WHERE dedupStatus = 'POSSIBLE_DUPLICATE'") fun observePossibleDuplicateCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM transactions WHERE type = 'REFUND' AND refundOfId IS NULL AND excluded = 0") fun observeUnmatchedRefundCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM transactions WHERE type = 'REVERSAL' AND reversalOfId IS NULL AND excluded = 0") fun observeUnresolvedReversalCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM transactions WHERE incomplete = 1 AND excluded = 0") fun observeIncompleteCount(): Flow<Int>

    @Query("""SELECT * FROM transactions WHERE type IN ('EXTERNAL_TRANSFER','INCOME') AND transferPeerId IS NULL AND excluded = 0
              AND occurredAt > :since ORDER BY occurredAt DESC LIMIT 500""")
    suspend fun unlinkedTransfers(since: Long): List<TransactionEntity>

    @Query("UPDATE transactions SET merchantId = :merchantId WHERE merchantKey = :key AND merchantId IS NULL")
    suspend fun attachMerchant(key: String, merchantId: Long)

    @Query("DELETE FROM transactions") suspend fun deleteAll()
    @Query("SELECT * FROM transactions ORDER BY id") suspend fun all(): List<TransactionEntity>
    @Query("SELECT * FROM transactions ORDER BY id LIMIT :limit OFFSET :offset") suspend fun page(limit: Int, offset: Int): List<TransactionEntity>
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(items: List<TransactionEntity>)
}

@Dao
interface RawNotificationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(n: RawNotificationEntity): Long
    @Update suspend fun update(n: RawNotificationEntity)
    @Query("SELECT * FROM raw_notifications WHERE id = :id") suspend fun get(id: Long): RawNotificationEntity?
    @Query("SELECT * FROM raw_notifications WHERE transactionId = :txId ORDER BY postedAt") suspend fun forTransaction(txId: Long): List<RawNotificationEntity>
    @Query("SELECT * FROM raw_notifications WHERE transactionId = :txId ORDER BY postedAt") fun observeForTransaction(txId: Long): Flow<List<RawNotificationEntity>>
    @Query("SELECT * FROM raw_notifications WHERE transactionId IN (:txIds)") suspend fun forTransactions(txIds: List<Long>): List<RawNotificationEntity>
    @Query("SELECT * FROM raw_notifications WHERE sourcePackage = :pkg AND notificationKey = :key AND postedAt = :postedAt AND contentHash = :hash LIMIT 1")
    suspend fun findExact(pkg: String, key: String, postedAt: Long, hash: String): RawNotificationEntity?
    @Query("SELECT * FROM raw_notifications WHERE parseStatus != 'IGNORED' ORDER BY receivedAt DESC LIMIT :limit") fun observeRecent(limit: Int): Flow<List<RawNotificationEntity>>
    /** "Not a payment": keeps only the dedup fingerprint (so re-delivery stays ignored) and erases the content. */
    @Query("UPDATE raw_notifications SET parseStatus = 'IGNORED', title = NULL, text = NULL, decisionLog = NULL, parseError = 'dismissed by user' WHERE id = :id AND parseStatus = 'FAILED'")
    suspend fun dismiss(id: Long)
    @Query("UPDATE raw_notifications SET parseStatus = 'IGNORED', title = NULL, text = NULL, decisionLog = NULL, parseError = 'dismissed by user' WHERE parseStatus = 'FAILED'")
    suspend fun dismissAllFailed()
    @Query("SELECT * FROM raw_notifications WHERE parseStatus = 'FAILED' ORDER BY receivedAt DESC LIMIT 500") fun observeFailed(): Flow<List<RawNotificationEntity>>
    @Query("SELECT COUNT(*) FROM raw_notifications WHERE parseStatus = 'FAILED'") fun observeFailedCount(): Flow<Int>
    @Query("SELECT * FROM raw_notifications WHERE parseStatus = 'FAILED' ORDER BY postedAt") suspend fun failedList(): List<RawNotificationEntity>
    @Query("UPDATE raw_notifications SET transactionId = :to WHERE transactionId = :from") suspend fun relink(from: Long, to: Long)
    @Query("UPDATE raw_notifications SET transactionId = :txId WHERE id = :id") suspend fun link(id: Long, txId: Long?)
    @Query("DELETE FROM raw_notifications WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM raw_notifications WHERE receivedAt < :before AND parseStatus IN ('FAILED','REPEAT','IGNORED')") suspend fun pruneDiagnostics(before: Long)
    @Query("SELECT * FROM raw_notifications ORDER BY id") suspend fun all(): List<RawNotificationEntity>
    @Insert suspend fun insertAll(items: List<RawNotificationEntity>)
    @Query("DELETE FROM raw_notifications") suspend fun deleteAll()
}

@Dao
interface NotificationSourceDao {
    @Upsert suspend fun upsert(s: NotificationSourceEntity)
    @Query("SELECT * FROM notification_sources ORDER BY label") fun observeAll(): Flow<List<NotificationSourceEntity>>
    @Query("SELECT * FROM notification_sources WHERE packageName = :pkg") suspend fun get(pkg: String): NotificationSourceEntity?
    @Query("SELECT packageName FROM notification_sources WHERE enabled = 1") suspend fun enabledPackages(): List<String>
    @Query("UPDATE notification_sources SET lastSeenAt = :at WHERE packageName = :pkg") suspend fun touch(pkg: String, at: Long)
    @Query("DELETE FROM notification_sources WHERE packageName = :pkg") suspend fun delete(pkg: String)
    @Query("SELECT * FROM notification_sources") suspend fun all(): List<NotificationSourceEntity>
}

@Dao
interface CategoryDao {
    @Insert suspend fun insert(c: CategoryEntity): Long
    @Update suspend fun update(c: CategoryEntity)
    @Query("SELECT * FROM categories WHERE archived = 0 ORDER BY sortOrder, name") fun observeActive(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories ORDER BY sortOrder, name") suspend fun all(): List<CategoryEntity>
    @Query("SELECT * FROM categories WHERE id = :id") suspend fun get(id: Long): CategoryEntity?
    @Query("SELECT * FROM categories WHERE systemKey = :key") suspend fun bySystemKey(key: String): CategoryEntity?
    @Query("SELECT COUNT(*) FROM categories") suspend fun count(): Int
    @Insert suspend fun insertSub(s: SubcategoryEntity): Long
    @Update suspend fun updateSub(s: SubcategoryEntity)
    @Query("SELECT * FROM subcategories WHERE archived = 0 ORDER BY name") fun observeSubs(): Flow<List<SubcategoryEntity>>
    @Query("SELECT * FROM subcategories") suspend fun allSubs(): List<SubcategoryEntity>
}

@Dao
interface MerchantDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(m: MerchantEntity): Long
    @Update suspend fun update(m: MerchantEntity)
    @Query("SELECT * FROM merchants WHERE normalizedName = :key") suspend fun byKey(key: String): MerchantEntity?
    @Query("SELECT * FROM merchants WHERE id = :id") suspend fun get(id: Long): MerchantEntity?
    @Query("SELECT * FROM merchants WHERE id = :id") fun observe(id: Long): Flow<MerchantEntity?>
    @Query("SELECT * FROM merchants ORDER BY COALESCE(displayName, originalName) COLLATE NOCASE") fun observeAll(): Flow<List<MerchantEntity>>
    @Query("SELECT * FROM merchants") suspend fun all(): List<MerchantEntity>
}

@Dao
interface CardDao {
    @Insert suspend fun insert(c: PaymentCardEntity): Long
    @Update suspend fun update(c: PaymentCardEntity)
    @Query("DELETE FROM payment_cards WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM payment_cards ORDER BY active DESC, name") fun observeAll(): Flow<List<PaymentCardEntity>>
    @Query("SELECT * FROM payment_cards") suspend fun all(): List<PaymentCardEntity>
    @Query("SELECT * FROM payment_cards WHERE lastFour = :suffix AND active = 1") suspend fun bySuffix(suffix: String): List<PaymentCardEntity>
}

@Dao
interface GroupDao {
    @Insert suspend fun insert(g: ExpenseGroupEntity): Long
    @Update suspend fun update(g: ExpenseGroupEntity)
    @Query("SELECT * FROM expense_groups WHERE archived = 0 ORDER BY id") fun observeActive(): Flow<List<ExpenseGroupEntity>>
    @Query("SELECT * FROM expense_groups") suspend fun all(): List<ExpenseGroupEntity>
    @Query("SELECT * FROM expense_groups WHERE systemKey = :key") suspend fun bySystemKey(key: String): ExpenseGroupEntity?
}

@Dao
interface BudgetDao {
    @Insert suspend fun insert(b: BudgetEntity): Long
    @Update suspend fun update(b: BudgetEntity)
    @Query("DELETE FROM budgets WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM budgets ORDER BY active DESC, name") fun observeAll(): Flow<List<BudgetEntity>>
    @Query("SELECT * FROM budgets") suspend fun all(): List<BudgetEntity>
}

@Dao
interface RecurringDao {
    @Upsert suspend fun upsert(r: RecurringPaymentEntity): Long
    @Update suspend fun update(r: RecurringPaymentEntity)
    @Query("SELECT * FROM recurring_payments WHERE merchantKey = :key AND currency = :currency") suspend fun find(key: String, currency: String): RecurringPaymentEntity?
    @Query("SELECT * FROM recurring_payments WHERE status != 'DISMISSED' ORDER BY expectedAmountMinor DESC") fun observeVisible(): Flow<List<RecurringPaymentEntity>>
    @Query("SELECT * FROM recurring_payments") suspend fun all(): List<RecurringPaymentEntity>
    @Query("SELECT * FROM recurring_payments WHERE id = :id") suspend fun get(id: Long): RecurringPaymentEntity?
}

@Dao
interface RuleDao {
    @Insert suspend fun insert(r: CategorizationRuleEntity): Long
    @Update suspend fun update(r: CategorizationRuleEntity)
    @Query("DELETE FROM categorization_rules WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM categorization_rules ORDER BY priority DESC, id") fun observeAll(): Flow<List<CategorizationRuleEntity>>
    @Query("SELECT * FROM categorization_rules WHERE active = 1") suspend fun active(): List<CategorizationRuleEntity>
    @Query("SELECT * FROM categorization_rules") suspend fun all(): List<CategorizationRuleEntity>
    @Query("SELECT * FROM categorization_rules WHERE id = :id") suspend fun get(id: Long): CategorizationRuleEntity?
}

@Dao
interface SettingsDao {
    @Upsert suspend fun put(s: AppSettingEntity)
    @Query("SELECT value FROM app_settings WHERE `key` = :key") suspend fun get(key: String): String?
    @Query("SELECT * FROM app_settings") fun observeAll(): Flow<List<AppSettingEntity>>
    @Query("SELECT * FROM app_settings") suspend fun all(): List<AppSettingEntity>
    @Query("DELETE FROM app_settings WHERE `key` = :key") suspend fun remove(key: String)
}

@Dao
interface AuditLogDao {
    @Insert suspend fun insert(e: TransactionAuditLogEntity): Long
    @Query("SELECT * FROM transaction_audit_log WHERE transactionId = :txId ORDER BY timestamp DESC, id DESC") fun observeFor(txId: Long): Flow<List<TransactionAuditLogEntity>>
    @Query("SELECT * FROM transaction_audit_log WHERE transactionId = :txId ORDER BY timestamp, id") suspend fun forTransaction(txId: Long): List<TransactionAuditLogEntity>
    @Query("SELECT * FROM transaction_audit_log ORDER BY id") suspend fun all(): List<TransactionAuditLogEntity>
    @Query("SELECT * FROM transaction_audit_log WHERE changeType LIKE 'AI_%' ORDER BY timestamp DESC LIMIT 500") fun observeAiDecisions(): Flow<List<TransactionAuditLogEntity>>
}

@Dao
interface RateDao {
    @Upsert suspend fun upsert(r: CurrencyRateEntity)
    @Query("DELETE FROM currency_rates WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM currency_rates ORDER BY currency, effectiveFromEpochDay DESC") fun observeAll(): Flow<List<CurrencyRateEntity>>
    @Query("SELECT * FROM currency_rates") suspend fun all(): List<CurrencyRateEntity>
    @Query("SELECT * FROM currency_rates WHERE currency = :currency AND effectiveFromEpochDay <= :epochDay ORDER BY effectiveFromEpochDay DESC LIMIT 1")
    suspend fun rateFor(currency: String, epochDay: Long): CurrencyRateEntity?
}

@Dao
interface TransferDao {
    @Insert suspend fun insert(l: LinkedTransferEntity): Long
    @Query("DELETE FROM linked_transfers WHERE outgoingId = :id OR incomingId = :id") suspend fun unlink(id: Long)
    @Query("SELECT * FROM linked_transfers") suspend fun all(): List<LinkedTransferEntity>
}

@Dao
interface ParserTemplateDao {
    @Upsert suspend fun upsert(t: ParserTemplateEntity): Long
    @Query("DELETE FROM parser_templates WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM parser_templates ORDER BY name") fun observeAll(): Flow<List<ParserTemplateEntity>>
    @Query("SELECT * FROM parser_templates WHERE active = 1") suspend fun active(): List<ParserTemplateEntity>
    @Query("SELECT * FROM parser_templates") suspend fun all(): List<ParserTemplateEntity>
}

@Dao
interface AiDao {
    @Insert suspend fun insertFinding(f: AiFindingEntity): Long
    @Update suspend fun updateFinding(f: AiFindingEntity)
    @Query("SELECT * FROM ai_findings WHERE id = :id") suspend fun finding(id: Long): AiFindingEntity?
    @Query("SELECT * FROM ai_findings WHERE status = 'OPEN' ORDER BY CASE severity WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END, confidence DESC") fun observeOpen(): Flow<List<AiFindingEntity>>
    @Query("SELECT * FROM ai_findings ORDER BY createdAt DESC LIMIT 1000") fun observeAll(): Flow<List<AiFindingEntity>>
    @Query("SELECT COUNT(*) FROM ai_findings WHERE status = 'OPEN'") fun observeOpenCount(): Flow<Int>
    @Query("SELECT DISTINCT transactionId FROM ai_findings WHERE status = 'OPEN'") suspend fun unresolvedTransactionIds(): List<Long>
    @Query("SELECT * FROM ai_findings WHERE transactionId = :txId AND issue = :issue AND status = 'OPEN' LIMIT 1") suspend fun openFinding(txId: Long, issue: String): AiFindingEntity?
    @Insert suspend fun insertRun(r: AiAuditRunEntity): Long
    @Update suspend fun updateRun(r: AiAuditRunEntity)
    @Query("SELECT * FROM ai_audit_runs ORDER BY startedAt DESC LIMIT 100") fun observeRuns(): Flow<List<AiAuditRunEntity>>
    @Upsert suspend fun putState(s: AiAuditStateEntity)
    @Query("SELECT * FROM ai_audit_state") suspend fun states(): List<AiAuditStateEntity>
    @Query("SELECT value FROM ai_cache WHERE `key` = :key") suspend fun cached(key: String): String?
    @Upsert suspend fun putCache(c: AiCacheEntity)
    @Query("DELETE FROM ai_cache WHERE createdAt < :before") suspend fun pruneCache(before: Long)
    @Query("DELETE FROM ai_findings") suspend fun clearFindings()
    @Query("DELETE FROM ai_audit_runs") suspend fun clearRuns()
    @Query("DELETE FROM ai_audit_state") suspend fun clearState()
    @Query("DELETE FROM ai_cache") suspend fun clearCache()
}

data class ChangeStamp(val maxUpdated: Long?, val cnt: Int)

@Dao
interface ChangeDao {
    /** Emits whenever any transaction changes — used to refresh computed statistics. */
    @Query("SELECT MAX(updatedAt) AS maxUpdated, COUNT(*) AS cnt FROM transactions") fun observeStamp(): Flow<ChangeStamp>
}
