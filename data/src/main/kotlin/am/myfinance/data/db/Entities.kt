package am.myfinance.data.db

import am.myfinance.domain.model.AccountingKind
import am.myfinance.domain.model.CategorizationRule
import am.myfinance.domain.model.CategorySource
import am.myfinance.domain.model.ChangeActor
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.TimeSource
import am.myfinance.domain.model.TransactionOrigin
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = SubcategoryEntity::class, parentColumns = ["id"], childColumns = ["subcategoryId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = MerchantEntity::class, parentColumns = ["id"], childColumns = ["merchantId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = PaymentCardEntity::class, parentColumns = ["id"], childColumns = ["cardId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = ExpenseGroupEntity::class, parentColumns = ["id"], childColumns = ["expenseGroupId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index("occurredAt"),
        Index(value = ["accountingKind", "occurredAt"]),
        Index(value = ["amountMinor", "currency", "occurredAt"]),
        Index("categoryId"), Index("subcategoryId"), Index("merchantId"), Index("cardId"), Index("expenseGroupId"),
        Index("dedupStatus"), Index("refundOfId"), Index("reversalOfId"), Index("status"), Index("recurringId"),
        Index("merchantKey"),
    ],
)
@kotlinx.serialization.Serializable
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amountMinor: Long,
    val currency: String,
    val primaryAmountMinor: Long?,
    val conversionRate: String?,
    val merchantId: Long?,
    val merchantRaw: String?,
    /** Normalized merchant key for fast grouping/matching. */
    val merchantKey: String,
    val description: String?,
    val occurredAt: Long,
    val timeSource: TimeSource,
    val postedAt: Long?,
    val settledAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val categoryId: Long?,
    val subcategoryId: Long?,
    val categorySource: CategorySource,
    val categoryRuleId: Long?,
    val categoryConfidence: Int,
    val suggestedCategoryId: Long?,
    val expenseGroupId: Long?,
    val cardId: Long?,
    val cardSuffix: String?,
    val type: TransactionType,
    val direction: Direction,
    val status: TransactionStatus,
    val notes: String?,
    val excluded: Boolean,
    val dedupStatus: DedupStatus,
    val duplicateOfId: Long?,
    val origin: TransactionOrigin,
    val refundOfId: Long?,
    val reversalOfId: Long?,
    val transferPeerId: Long?,
    val recurringId: Long?,
    val incomplete: Boolean,
    /** Derived by AccountingRules on every write. */
    val accountingKind: AccountingKind,
    /** Principal/interest/fee breakdown for loan repayments — only when stated by the source. */
    val loanPrincipalMinor: Long? = null,
    val loanInterestMinor: Long? = null,
    val loanFeeMinor: Long? = null,
)

enum class ParseStatus { PARSED, FAILED, REPEAT, IGNORED }

@Entity(
    tableName = "raw_notifications",
    foreignKeys = [ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.SET_NULL)],
    indices = [
        Index(value = ["sourcePackage", "notificationKey", "postedAt", "contentHash"], unique = true),
        Index("transactionId"), Index("postedAt"), Index("parseStatus"), Index("contentHash"),
    ],
)
@kotlinx.serialization.Serializable
data class RawNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourcePackage: String,
    val notificationKey: String,
    val postedAt: Long,
    val receivedAt: Long,
    val title: String?,
    /** Redacted body text — never contains OTPs (those are dropped before storage). */
    val text: String?,
    val contentHash: String,
    val parseStatus: ParseStatus,
    val parserId: String?,
    val parseError: String?,
    val parsedKind: ParsedKind?,
    val parsedAmount: String?,
    val parsedCurrency: String?,
    val parsedMerchant: String?,
    val parsedCard: String?,
    val parsedTime: Long?,
    val parserConfidence: Int?,
    /** A single FK → a notification can belong to at most one transaction. */
    val transactionId: Long?,
    /** Human-readable reconciliation decision and scores (deduplication diagnostics). */
    val decisionLog: String?,
    val matchScore: Int?,
)

@Entity(tableName = "notification_sources")
@kotlinx.serialization.Serializable
data class NotificationSourceEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val enabled: Boolean,
    val isMessaging: Boolean,
    /** Comma-separated sender names for SMS apps (e.g. "EXAMPLEBANK,ACBA"). */
    val allowedSenders: String,
    val addedAt: Long,
    val lastSeenAt: Long?,
)

@Entity(tableName = "categories", indices = [Index(value = ["systemKey"], unique = true), Index("name")])
@kotlinx.serialization.Serializable
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val systemKey: String?,
    val iconKey: String,
    val colorArgb: Long,
    val essential: Boolean,
    val isSystem: Boolean,
    val archived: Boolean,
    val sortOrder: Int,
    val defaultGroupId: Long?,
    val renamed: Boolean = false,
)

@Entity(
    tableName = "subcategories",
    foreignKeys = [ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("categoryId")],
)
@kotlinx.serialization.Serializable
data class SubcategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val name: String,
    val archived: Boolean = false,
)

@Entity(
    tableName = "merchants",
    foreignKeys = [ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["defaultCategoryId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index(value = ["normalizedName"], unique = true), Index("defaultCategoryId")],
)
@kotlinx.serialization.Serializable
data class MerchantEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originalName: String,
    val normalizedName: String,
    val displayName: String?,
    val defaultCategoryId: Long?,
    val notes: String?,
    val createdAt: Long,
)

@Entity(tableName = "payment_cards", indices = [Index("lastFour")])
@kotlinx.serialization.Serializable
data class PaymentCardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val bankName: String?,
    /** Only the last four digits are ever stored. */
    val lastFour: String,
    val currency: String,
    val cardType: String,
    val sourcePackages: String,
    val active: Boolean,
    val isOwn: Boolean = true,
)

@Entity(tableName = "expense_groups", indices = [Index(value = ["systemKey"], unique = true)])
@kotlinx.serialization.Serializable
data class ExpenseGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val systemKey: String?,
    val colorArgb: Long,
    val archived: Boolean,
)

enum class BudgetPeriod { MONTHLY, WEEKLY, YEARLY, CUSTOM }

@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ExpenseGroupEntity::class, parentColumns = ["id"], childColumns = ["expenseGroupId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("categoryId"), Index("expenseGroupId")],
)
@kotlinx.serialization.Serializable
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** null + null = overall budget. */
    val categoryId: Long?,
    val expenseGroupId: Long?,
    val limitMinor: Long,
    val currency: String,
    val period: BudgetPeriod,
    val customStartEpochDay: Long?,
    val customEndEpochDay: Long?,
    val warnPercent: Int,
    val active: Boolean,
    /** "periodKey:STATE" of the last alert sent, to avoid repeating notifications. */
    val lastAlert: String?,
)

enum class RecurringStatus { SUGGESTED, CONFIRMED, DISMISSED }

@Entity(tableName = "recurring_payments", indices = [Index(value = ["merchantKey", "currency"], unique = true)])
@kotlinx.serialization.Serializable
data class RecurringPaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val merchantKey: String,
    val displayName: String,
    val cadence: String,
    val expectedAmountMinor: Long,
    val currency: String,
    val amountVaries: Boolean,
    val nextExpectedEpochDay: Long?,
    val lastOccurrenceEpochDay: Long?,
    val occurrences: Int,
    val confidence: Int,
    val status: RecurringStatus,
    val categoryId: Long?,
    val updatedAt: Long,
)

@Entity(
    tableName = "categorization_rules",
    foreignKeys = [ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("categoryId"), Index("active")],
)
@kotlinx.serialization.Serializable
data class CategorizationRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val merchantPattern: String?,
    val matchMode: CategorizationRule.MatchMode,
    val descriptionContains: String?,
    val minAmountMinor: Long?,
    val maxAmountMinor: Long?,
    val currency: String?,
    val transactionType: TransactionType?,
    val cardId: Long?,
    val categoryId: Long,
    val subcategoryId: Long?,
    val expenseGroupId: Long?,
    val priority: Int,
    val active: Boolean,
    val createdFromCorrection: Boolean,
    val createdAt: Long,
)

@Entity(tableName = "app_settings")
@kotlinx.serialization.Serializable
data class AppSettingEntity(@PrimaryKey val key: String, val value: String)

@Entity(tableName = "transaction_audit_log", indices = [Index("transactionId"), Index("timestamp")])
@kotlinx.serialization.Serializable
data class TransactionAuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Not a FK: history survives deletion of the transaction. */
    val transactionId: Long,
    val timestamp: Long,
    val changeType: String,
    val field: String?,
    val oldValue: String?,
    val newValue: String?,
    val actor: ChangeActor,
    val reason: String?,
)

@Entity(tableName = "currency_rates", indices = [Index(value = ["currency", "effectiveFromEpochDay"], unique = true)])
@kotlinx.serialization.Serializable
data class CurrencyRateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val currency: String,
    /** Units of primary currency per 1 unit of [currency], as exact decimal string. */
    val rateToPrimary: String,
    val effectiveFromEpochDay: Long,
    val createdAt: Long,
)

@Entity(
    tableName = "linked_transfers",
    foreignKeys = [
        ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["outgoingId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["incomingId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["outgoingId"], unique = true), Index(value = ["incomingId"], unique = true)],
)
@kotlinx.serialization.Serializable
data class LinkedTransferEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val outgoingId: Long,
    val incomingId: Long,
    val createdAt: Long,
    val manual: Boolean,
)

@Entity(tableName = "parser_templates", indices = [Index("packageName")])
@kotlinx.serialization.Serializable
data class ParserTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val packageName: String,
    val pattern: String,
    val kind: ParsedKind,
    val defaultCurrency: String?,
    val active: Boolean,
)

enum class FindingStatus { OPEN, ACCEPTED, REJECTED, DISMISSED }

@Entity(tableName = "ai_findings", indices = [Index("transactionId"), Index("status"), Index("runId")])
@kotlinx.serialization.Serializable
data class AiFindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: Long?,
    val transactionId: Long,
    val issue: String,
    val field: String,
    val suggestedValue: String?,
    val relatedTransactionId: Long?,
    val explanation: String,
    val confidence: Int,
    val severity: String,
    val action: String,
    val status: FindingStatus,
    val engine: String,
    val createdAt: Long,
    val resolvedAt: Long?,
    val resolutionNote: String?,
)

@Entity(tableName = "ai_audit_runs", indices = [Index("startedAt")])
@kotlinx.serialization.Serializable
data class AiAuditRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val finishedAt: Long?,
    val trigger: String,
    val analyzed: Int,
    val findings: Int,
    val rejectedByValidation: Int,
    val status: String,
    val error: String?,
)

@Entity(tableName = "ai_audit_state")
@kotlinx.serialization.Serializable
data class AiAuditStateEntity(@PrimaryKey val transactionId: Long, val fingerprint: String, val auditedAt: Long)

@Entity(tableName = "ai_cache", indices = [Index("createdAt")])
@kotlinx.serialization.Serializable
data class AiCacheEntity(@PrimaryKey val key: String, val value: String, val createdAt: Long)
