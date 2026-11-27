package am.myfinance.domain.model

/** Economic nature of a transaction. Lifecycle state lives in [TransactionStatus]. */
enum class TransactionType {
    EXPENSE,
    INCOME,
    REFUND,
    INTERNAL_TRANSFER,
    EXTERNAL_TRANSFER,
    LOAN_REPAYMENT,
    CREDIT_CARD_REPAYMENT,
    CASH_WITHDRAWAL,
    BANK_COMMISSION,
    /** A reversal/cancellation record that could not (yet) be applied to its original. */
    REVERSAL,
}

/** Money direction relative to the user. */
enum class Direction { DEBIT, CREDIT }

enum class TransactionStatus {
    PENDING, CONFIRMED, DECLINED, CANCELLED, REVERSED, PARTIALLY_REFUNDED, FULLY_REFUNDED;

    val isVoid: Boolean get() = this == DECLINED || this == CANCELLED || this == REVERSED
}

enum class DedupStatus {
    /** Single source, no suspicion. */
    UNIQUE,
    /** Several notifications were confidently merged into this one transaction. */
    MERGED,
    /** Might duplicate [Transaction.duplicateOfId]; NOT counted until the user reviews it. */
    POSSIBLE_DUPLICATE,
    /** The user reviewed a suspected duplicate and confirmed both are separate purchases. */
    CONFIRMED_DISTINCT,
}

enum class TransactionOrigin { NOTIFICATION, MANUAL, IMPORT }

enum class TimeSource { PARSED_FROM_TEXT, NOTIFICATION_POSTED, MANUAL }

enum class CategorySource { RULE, MERCHANT_DEFAULT, HISTORY, KEYWORD, MANUAL, INHERITED, NONE }

/** How a transaction affects totals. Derived — never edited directly. */
enum class AccountingKind { EXPENSE, INCOME, EXPENSE_REDUCTION, NONE }

enum class ChangeActor { AUTOMATIC, MANUAL }
