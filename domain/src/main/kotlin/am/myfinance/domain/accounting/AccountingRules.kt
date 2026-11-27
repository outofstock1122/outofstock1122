package am.myfinance.domain.accounting

import am.myfinance.domain.model.AccountingKind
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.Transaction
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType

/**
 * The single source of truth for "does this transaction count, and how?".
 * Every write path recomputes [Transaction.accountingKind] through [classify], and all statistics are
 * plain SQL sums over that column — so dashboards, reports and budgets cannot disagree.
 *
 * Full rationale: docs/FINANCIAL_RULES.md
 */
data class AccountingPolicy(
    /** Pending holds count as spent by default: the money is already unavailable. */
    val countPending: Boolean = true,
    /** Cash withdrawals count as expenses by default, since cash spending is not otherwise tracked. */
    val countCashWithdrawals: Boolean = true,
)

object AccountingRules {

    fun classify(t: Transaction, policy: AccountingPolicy = AccountingPolicy()): AccountingKind {
        if (t.excluded) return AccountingKind.NONE
        if (t.dedupStatus == DedupStatus.POSSIBLE_DUPLICATE) return AccountingKind.NONE
        if (t.status.isVoid) return AccountingKind.NONE
        if (t.status == TransactionStatus.PENDING && !policy.countPending) return AccountingKind.NONE
        return when (t.type) {
            TransactionType.EXPENSE,
            TransactionType.LOAN_REPAYMENT,
            TransactionType.BANK_COMMISSION -> if (t.direction == Direction.DEBIT) AccountingKind.EXPENSE else AccountingKind.EXPENSE_REDUCTION
            TransactionType.CASH_WITHDRAWAL -> if (policy.countCashWithdrawals) AccountingKind.EXPENSE else AccountingKind.NONE
            TransactionType.EXTERNAL_TRANSFER -> if (t.direction == Direction.DEBIT) AccountingKind.EXPENSE else AccountingKind.INCOME
            TransactionType.INCOME -> AccountingKind.INCOME
            TransactionType.REFUND -> AccountingKind.EXPENSE_REDUCTION
            TransactionType.INTERNAL_TRANSFER,
            TransactionType.CREDIT_CARD_REPAYMENT,
            TransactionType.REVERSAL -> AccountingKind.NONE
        }
    }

    fun withAccounting(t: Transaction, policy: AccountingPolicy = AccountingPolicy()): Transaction =
        t.copy(accountingKind = classify(t, policy))

    /** Natural direction for a type (used for manual entry defaults and parsed notifications). */
    fun defaultDirection(type: TransactionType): Direction = when (type) {
        TransactionType.INCOME, TransactionType.REFUND -> Direction.CREDIT
        else -> Direction.DEBIT
    }

    /** Status after applying refunds totalling [refundedMinor] to an original of [originalMinor]. */
    fun refundStatus(originalMinor: Long, refundedMinor: Long, current: TransactionStatus): TransactionStatus = when {
        current.isVoid -> current
        refundedMinor <= 0 -> if (current == TransactionStatus.PARTIALLY_REFUNDED || current == TransactionStatus.FULLY_REFUNDED) TransactionStatus.CONFIRMED else current
        refundedMinor >= originalMinor -> TransactionStatus.FULLY_REFUNDED
        else -> TransactionStatus.PARTIALLY_REFUNDED
    }
}
