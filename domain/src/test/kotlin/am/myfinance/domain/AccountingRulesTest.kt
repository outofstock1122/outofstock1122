package am.myfinance.domain

import am.myfinance.domain.Fixtures.WALLET
import am.myfinance.domain.Fixtures.at
import am.myfinance.domain.Fixtures.incoming
import am.myfinance.domain.Fixtures.txFrom
import am.myfinance.domain.accounting.AccountingPolicy
import am.myfinance.domain.accounting.AccountingRules
import am.myfinance.domain.model.AccountingKind
import am.myfinance.domain.model.DedupStatus
import am.myfinance.domain.model.Direction
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.model.TransactionType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AccountingRulesTest {
    private val base = txFrom(1, incoming(WALLET, "5500", "SAS", at(10, 0)))

    @Test fun `confirmed purchase is an expense`() {
        assertThat(AccountingRules.classify(base)).isEqualTo(AccountingKind.EXPENSE)
    }

    @Test fun `acceptance 4 - cancelled declined and reversed payments are not counted`() {
        for (s in listOf(TransactionStatus.CANCELLED, TransactionStatus.DECLINED, TransactionStatus.REVERSED)) {
            assertThat(AccountingRules.classify(base.copy(status = s))).isEqualTo(AccountingKind.NONE)
        }
    }

    @Test fun `refunds reduce expenses and refunded originals stay counted`() {
        assertThat(AccountingRules.classify(base.copy(type = TransactionType.REFUND, direction = Direction.CREDIT))).isEqualTo(AccountingKind.EXPENSE_REDUCTION)
        assertThat(AccountingRules.classify(base.copy(status = TransactionStatus.FULLY_REFUNDED))).isEqualTo(AccountingKind.EXPENSE)
    }

    @Test fun `acceptance 7 - internal transfers and card repayments are neutral`() {
        assertThat(AccountingRules.classify(base.copy(type = TransactionType.INTERNAL_TRANSFER))).isEqualTo(AccountingKind.NONE)
        assertThat(AccountingRules.classify(base.copy(type = TransactionType.INTERNAL_TRANSFER, direction = Direction.CREDIT))).isEqualTo(AccountingKind.NONE)
        assertThat(AccountingRules.classify(base.copy(type = TransactionType.CREDIT_CARD_REPAYMENT))).isEqualTo(AccountingKind.NONE)
    }

    @Test fun `possible duplicates and excluded transactions are not counted`() {
        assertThat(AccountingRules.classify(base.copy(dedupStatus = DedupStatus.POSSIBLE_DUPLICATE))).isEqualTo(AccountingKind.NONE)
        assertThat(AccountingRules.classify(base.copy(excluded = true))).isEqualTo(AccountingKind.NONE)
    }

    @Test fun `pending and cash withdrawals follow policy`() {
        val pending = base.copy(status = TransactionStatus.PENDING)
        assertThat(AccountingRules.classify(pending)).isEqualTo(AccountingKind.EXPENSE)
        assertThat(AccountingRules.classify(pending, AccountingPolicy(countPending = false))).isEqualTo(AccountingKind.NONE)
        val cash = base.copy(type = TransactionType.CASH_WITHDRAWAL)
        assertThat(AccountingRules.classify(cash, AccountingPolicy(countCashWithdrawals = false))).isEqualTo(AccountingKind.NONE)
    }

    @Test fun `loan repayment is expense and external incoming transfer is income`() {
        assertThat(AccountingRules.classify(base.copy(type = TransactionType.LOAN_REPAYMENT))).isEqualTo(AccountingKind.EXPENSE)
        assertThat(AccountingRules.classify(base.copy(type = TransactionType.EXTERNAL_TRANSFER, direction = Direction.CREDIT))).isEqualTo(AccountingKind.INCOME)
    }

    @Test fun `refund status follows refunded total`() {
        assertThat(AccountingRules.refundStatus(1000, 400, TransactionStatus.CONFIRMED)).isEqualTo(TransactionStatus.PARTIALLY_REFUNDED)
        assertThat(AccountingRules.refundStatus(1000, 1000, TransactionStatus.PARTIALLY_REFUNDED)).isEqualTo(TransactionStatus.FULLY_REFUNDED)
        assertThat(AccountingRules.refundStatus(1000, 0, TransactionStatus.FULLY_REFUNDED)).isEqualTo(TransactionStatus.CONFIRMED)
    }
}
