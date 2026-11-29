package am.myfinance.domain

import am.myfinance.domain.Fixtures.BANK
import am.myfinance.domain.Fixtures.WALLET
import am.myfinance.domain.Fixtures.at
import am.myfinance.domain.Fixtures.candidate
import am.myfinance.domain.Fixtures.incoming
import am.myfinance.domain.Fixtures.txFrom
import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.TransactionStatus
import am.myfinance.domain.reconciliation.LinkDecision
import am.myfinance.domain.reconciliation.PaymentDecision
import am.myfinance.domain.reconciliation.ReconciliationEngine
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReconciliationEngineTest {
    private val engine = ReconciliationEngine()

    @Test fun `acceptance 1 - wallet and bank notifications of one purchase merge`() {
        val w = incoming(WALLET, "5500", "SAS", at(14, 32), card = "1234")
        val b = incoming(BANK, "5500.00", "SAS SUPERMARKET LLC", at(14, 32) + 20_000, card = "1234")
        val d = engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))
        assertThat(d).isInstanceOf(PaymentDecision.Merge::class.java)
        assertThat((d as PaymentDecision.Merge).transactionId).isEqualTo(1)
    }

    @Test fun `merge works when bank arrives first`() {
        val b = incoming(BANK, "5500", "SAS SUPERMARKET", at(14, 32), card = "1234")
        val w = incoming(WALLET, "5500", "SAS", at(14, 33), card = "1234")
        assertThat(engine.matchPayment(w, listOf(candidate(txFrom(1, b), b)))).isInstanceOf(PaymentDecision.Merge::class.java)
    }

    @Test fun `acceptance 2 - two identical purchases from the same app stay separate`() {
        val w1 = incoming(WALLET, "5500", "SAS", at(14, 32), card = "1234")
        val w2 = incoming(WALLET, "5500", "SAS", at(14, 35), card = "1234")
        val d = engine.matchPayment(w2, listOf(candidate(txFrom(1, w1), w1)))
        assertThat(d).isInstanceOf(PaymentDecision.New::class.java)
    }

    @Test fun `two identical purchases each reported by wallet and bank produce two transactions`() {
        val w1 = incoming(WALLET, "5500", "SAS", at(14, 32), card = "1234")
        val b1 = incoming(BANK, "5500", "SAS", at(14, 32), card = "1234")
        val w2 = incoming(WALLET, "5500", "SAS", at(14, 35), card = "1234")
        val b2 = incoming(BANK, "5500", "SAS", at(14, 35), card = "1234")
        val t1 = txFrom(1, w1)
        // b1 merges into t1
        assertThat(engine.matchPayment(b1, listOf(candidate(t1, w1)))).isInstanceOf(PaymentDecision.Merge::class.java)
        // w2 cannot join t1 (already has a wallet notification)
        assertThat(engine.matchPayment(w2, listOf(candidate(t1, w1, b1)))).isInstanceOf(PaymentDecision.New::class.java)
        val t2 = txFrom(2, w2)
        // b2 must join t2, not t1 (t1 already has a bank notification)
        val d = engine.matchPayment(b2, listOf(candidate(t1, w1, b1), candidate(t2, w2)))
        assertThat(d).isInstanceOf(PaymentDecision.Merge::class.java)
        assertThat((d as PaymentDecision.Merge).transactionId).isEqualTo(2)
    }

    @Test fun `acceptance 3 - delayed bank notification matches earlier wallet notification`() {
        val w = incoming(WALLET, "12900", "Yerevan City", at(10, 5), card = "5678")
        val b = incoming(BANK, "12,900.00", "YEREVAN CITY SUPERMARKET", at(11, 40), card = "5678")
        val d = engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))
        assertThat(d).isInstanceOf(PaymentDecision.Merge::class.java)
    }

    @Test fun `delayed bank notification with stated transaction time matches strongly`() {
        val w = incoming(WALLET, "3000", "Coffee House", at(9, 0))
        val b = incoming(BANK, "3000", "COFFEE HOUSE", at(13, 0), stated = at(9, 0))
        val d = engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))
        assertThat((d as PaymentDecision.Merge).score).isAtLeast(90)
    }

    @Test fun `different cards never merge`() {
        val w = incoming(WALLET, "5500", "SAS", at(14, 32), card = "1234")
        val b = incoming(BANK, "5500", "SAS", at(14, 32), card = "9999")
        assertThat(engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))).isInstanceOf(PaymentDecision.New::class.java)
    }

    @Test fun `different merchants never merge even with identical amount and time`() {
        val w = incoming(WALLET, "2000", "Yandex Go", at(8, 0))
        val b = incoming(BANK, "2000", "Natali Pharm", at(8, 0))
        assertThat(engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))).isInstanceOf(PaymentDecision.New::class.java)
    }

    @Test fun `same amount far apart in time does not merge`() {
        val w = incoming(WALLET, "5500", "SAS", at(9, 0))
        val b = incoming(BANK, "5500", "SAS", at(18, 0))
        assertThat(engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))).isInstanceOf(PaymentDecision.New::class.java)
    }

    @Test fun `notification without merchant or card goes to review not auto merge`() {
        val w = incoming(WALLET, "5500", "SAS", at(14, 32))
        val b = incoming(BANK, "5500", null, at(14, 33))
        val d = engine.matchPayment(b, listOf(candidate(txFrom(1, w), w)))
        assertThat(d).isInstanceOf(PaymentDecision.PossibleDuplicate::class.java)
    }

    @Test fun `ambiguous between two candidates asks for review`() {
        val w1 = incoming(WALLET, "5500", "SAS", at(14, 30))
        val w2 = incoming("com.samsung.android.spay", "5500", "SAS", at(14, 31))
        val b = incoming(BANK, "5500", "SAS", at(14, 31))
        val d = engine.matchPayment(b, listOf(candidate(txFrom(1, w1), w1), candidate(txFrom(2, w2), w2)))
        assertThat(d).isInstanceOf(PaymentDecision.PossibleDuplicate::class.java)
    }

    @Test fun `repeated notification after restart is an exact repeat`() {
        val w = incoming(WALLET, "5500", "SAS", at(14, 32), key = "k1", text = "same")
        val again = incoming(WALLET, "5500", "SAS", at(14, 32), key = "k1", text = "same")
        assertThat(engine.matchPayment(again, listOf(candidate(txFrom(1, w), w)))).isInstanceOf(PaymentDecision.ExactRepeat::class.java)
    }

    @Test fun `same text re-posted under another key within a minute is an exact repeat`() {
        val w = incoming(WALLET, "1000", "PHARMA", at(15, 26), card = "2876")
        val b1 = incoming(BANK, "1000", "PHARMA", at(15, 26) + 43_000, card = "2876", key = "k1", text = "C2C | 1,000.00 AMD | PHARMA")
        val b2 = incoming(BANK, "1000", "PHARMA", at(15, 26) + 43_000, card = "2876", key = "k2", text = "C2C | 1,000.00 AMD | PHARMA")
        assertThat(engine.matchPayment(b2, listOf(candidate(txFrom(1, w), w, b1)))).isInstanceOf(PaymentDecision.ExactRepeat::class.java)
    }

    @Test fun `same app same format seconds apart with different text asks for review instead of a new purchase`() {
        val w = incoming(WALLET, "1000", "PHARMA", at(15, 26), card = "2876")
        val b1 = incoming(BANK, "1000", "PHARMA", at(15, 26) + 43_000, card = "2876", key = "k1", text = "a")
        val b2 = incoming(BANK, "1000", "PHARMA", at(15, 26) + 44_000, card = "2876", key = "k2", text = "b")
        assertThat(engine.matchPayment(b2, listOf(candidate(txFrom(1, w), w, b1)))).isInstanceOf(PaymentDecision.PossibleDuplicate::class.java)
    }

    @Test fun `pending hold then confirmation from same bank updates status`() {
        val hold = incoming(BANK, "8000", "Shell", at(12, 0), card = "1234", kind = ParsedKind.PENDING_HOLD)
        val conf = incoming(BANK, "8000", "Shell", at(12, 2), card = "1234", kind = ParsedKind.PURCHASE)
        val d = engine.matchPayment(conf, listOf(candidate(txFrom(1, hold, status = TransactionStatus.PENDING), hold)))
        assertThat(d).isInstanceOf(PaymentDecision.Merge::class.java)
        assertThat((d as PaymentDecision.Merge).newStatus).isEqualTo(TransactionStatus.CONFIRMED)
    }

    @Test fun `declined notification marks the wallet purchase declined`() {
        val w = incoming(WALLET, "15000", "Zigzag", at(16, 0), card = "1234")
        val dcl = incoming(BANK, "15000", "ZIGZAG", at(16, 0), card = "1234", kind = ParsedKind.DECLINED)
        val d = engine.matchPayment(dcl, listOf(candidate(txFrom(1, w), w)))
        assertThat((d as PaymentDecision.Merge).newStatus).isEqualTo(TransactionStatus.DECLINED)
    }

    @Test fun `reversal is linked to the original purchase`() {
        val p = incoming(BANK, "7000", "Wildberries", at(10, 0, day = 10), card = "1234")
        val r = incoming(BANK, "7000", "WILDBERRIES", at(10, 0, day = 12), card = "1234", kind = ParsedKind.REVERSAL)
        val d = engine.matchReversal(r, listOf(candidate(txFrom(1, p), p)))
        assertThat(d).isInstanceOf(LinkDecision.Link::class.java)
    }

    @Test fun `reversal with two equally plausible originals stays unmatched`() {
        val p1 = incoming(BANK, "7000", "Wildberries", at(10, 0, day = 10), card = "1234")
        val p2 = incoming(BANK, "7000", "Wildberries", at(11, 0, day = 10), card = "1234")
        val r = incoming(BANK, "7000", "WILDBERRIES", at(10, 0, day = 12), card = "1234", kind = ParsedKind.REVERSAL)
        val d = engine.matchReversal(r, listOf(candidate(txFrom(1, p1), p1), candidate(txFrom(2, p2), p2)))
        assertThat(d).isInstanceOf(LinkDecision.Unmatched::class.java)
    }

    @Test fun `partial refund links to purchase with enough remaining amount`() {
        val p = incoming(BANK, "20000", "Zara", at(10, 0, day = 1), card = "1234")
        val r = incoming(BANK, "5000", "ZARA", at(10, 0, day = 5), card = "1234", kind = ParsedKind.REFUND)
        assertThat(engine.matchRefund(r, listOf(candidate(txFrom(1, p), p)))).isInstanceOf(LinkDecision.Link::class.java)
    }

    @Test fun `refund larger than remaining amount is not linked`() {
        val p = incoming(BANK, "20000", "Zara", at(10, 0, day = 1))
        val r = incoming(BANK, "5000", "Zara", at(10, 0, day = 5), kind = ParsedKind.REFUND)
        val d = engine.matchRefund(r, listOf(candidate(txFrom(1, p), p, refunded = 18_000_00)))
        assertThat(d).isInstanceOf(LinkDecision.Unmatched::class.java)
    }

    @Test fun `refund without merchant is never auto linked`() {
        val p = incoming(BANK, "5000", "Zara", at(10, 0, day = 1))
        val r = incoming(BANK, "5000", null, at(10, 0, day = 5), kind = ParsedKind.REFUND)
        assertThat(engine.matchRefund(r, listOf(candidate(txFrom(1, p), p)))).isInstanceOf(LinkDecision.Unmatched::class.java)
    }
}
