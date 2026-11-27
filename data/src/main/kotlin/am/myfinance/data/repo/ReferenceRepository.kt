package am.myfinance.data.repo

import am.myfinance.core.text.MerchantNormalizer
import am.myfinance.data.db.AppDatabase
import am.myfinance.data.db.CategorizationRuleEntity
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.CurrencyRateEntity
import am.myfinance.data.db.ExpenseGroupEntity
import am.myfinance.data.db.MerchantEntity
import am.myfinance.data.db.NotificationSourceEntity
import am.myfinance.data.db.ParserTemplateEntity
import am.myfinance.data.db.PaymentCardEntity
import am.myfinance.data.db.SubcategoryEntity
import am.myfinance.notifications.parser.TemplateParser
import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

/** Categories, groups, cards, merchants, rules, rates, monitored apps and parser templates. */
@Singleton
class ReferenceRepository @Inject constructor(
    private val db: AppDatabase,
    private val service: TransactionService,
    private val clock: Clock,
) {
    val categories: Flow<List<CategoryEntity>> = db.categories().observeActive()
    val subcategories: Flow<List<SubcategoryEntity>> = db.categories().observeSubs()
    val groups: Flow<List<ExpenseGroupEntity>> = db.groups().observeActive()
    val cards: Flow<List<PaymentCardEntity>> = db.cards().observeAll()
    val merchants: Flow<List<MerchantEntity>> = db.merchants().observeAll()
    val rules: Flow<List<CategorizationRuleEntity>> = db.rules().observeAll()
    val rates: Flow<List<CurrencyRateEntity>> = db.rates().observeAll()
    val sources: Flow<List<NotificationSourceEntity>> = db.sources().observeAll()
    val templates: Flow<List<ParserTemplateEntity>> = db.parserTemplates().observeAll()

    suspend fun saveCategory(c: CategoryEntity): Long {
        if (c.name.isBlank()) throw ValidationException("Name is required")
        return if (c.id == 0L) db.categories().insert(c.copy(isSystem = false, systemKey = null, sortOrder = 1000))
        else { db.categories().update(c.copy(renamed = c.renamed || db.categories().get(c.id)?.name != c.name)); c.id }
    }

    suspend fun archiveCategory(id: Long) {
        val c = db.categories().get(id) ?: return
        if (c.systemKey == "uncategorized") throw ValidationException("This category can't be archived")
        db.categories().update(c.copy(archived = true))
    }

    suspend fun saveSubcategory(s: SubcategoryEntity): Long {
        if (s.name.isBlank()) throw ValidationException("Name is required")
        return if (s.id == 0L) db.categories().insertSub(s) else { db.categories().updateSub(s); s.id }
    }

    suspend fun saveGroup(g: ExpenseGroupEntity): Long {
        if (g.name.isBlank()) throw ValidationException("Name is required")
        return if (g.id == 0L) db.groups().insert(g) else { db.groups().update(g); g.id }
    }

    suspend fun saveCard(c: PaymentCardEntity): Long {
        if (!Regex("\\d{4}").matches(c.lastFour)) throw ValidationException("Enter exactly the last 4 digits — never the full card number")
        if (c.name.isBlank()) throw ValidationException("Name is required")
        return if (c.id == 0L) db.cards().insert(c) else { db.cards().update(c); c.id }
    }

    suspend fun deleteCard(id: Long) = db.cards().delete(id)

    suspend fun saveMerchant(m: MerchantEntity) = db.merchants().update(m)

    suspend fun saveRule(r: CategorizationRuleEntity): Long {
        if (listOf(r.merchantPattern, r.descriptionContains, r.minAmountMinor, r.maxAmountMinor, r.currency, r.transactionType, r.cardId).all { it == null || (it is String && it.isBlank()) }) {
            throw ValidationException("A rule needs at least one condition")
        }
        val clean = r.copy(merchantPattern = r.merchantPattern?.trim()?.ifBlank { null }, descriptionContains = r.descriptionContains?.trim()?.ifBlank { null })
        return if (r.id == 0L) db.rules().insert(clean.copy(createdAt = clock.now())) else { db.rules().update(clean); r.id }
    }

    suspend fun deleteRule(id: Long) = db.rules().delete(id)

    /** Saving/removing a rate re-converts affected transactions (explicit user action, audit-logged). */
    suspend fun saveRate(currency: String, rate: String, effectiveFromEpochDay: Long) {
        val r = runCatching { BigDecimal(rate.trim().replace(',', '.')) }.getOrNull()
        if (r == null || r.signum() <= 0) throw ValidationException("Enter a positive rate")
        db.rates().upsert(CurrencyRateEntity(0, currency.uppercase(), r.stripTrailingZeros().toPlainString(), effectiveFromEpochDay, clock.now()))
        service.recomputeAll("Exchange rate for $currency changed")
    }

    suspend fun deleteRate(id: Long) { db.rates().delete(id); service.recomputeAll("Exchange rate removed") }

    suspend fun saveSource(s: NotificationSourceEntity) = db.sources().upsert(s)
    suspend fun removeSource(pkg: String) = db.sources().delete(pkg)

    suspend fun saveTemplate(t: ParserTemplateEntity): Long {
        TemplateParser.validate(t.pattern)?.let { throw ValidationException(it) }
        return db.parserTemplates().upsert(t)
    }

    suspend fun deleteTemplate(id: Long) = db.parserTemplates().delete(id)

    suspend fun merchantByKey(key: String) = db.merchants().byKey(MerchantNormalizer.normalize(key))
}
