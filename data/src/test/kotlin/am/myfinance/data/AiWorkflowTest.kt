package am.myfinance.data

import am.myfinance.ai.AiGateway
import am.myfinance.ai.AiSettings
import am.myfinance.ai.Assistant
import am.myfinance.ai.LlmClient
import am.myfinance.ai.LlmRequest
import am.myfinance.ai.LlmResponse
import am.myfinance.ai.Tool
import am.myfinance.ai.ToolCall
import am.myfinance.data.TestEnv.Companion.BANK
import am.myfinance.data.TestEnv.Companion.at
import am.myfinance.data.ai.AiRepository
import am.myfinance.data.ai.FinanceToolsImpl
import am.myfinance.data.ai.RoomAiStore
import am.myfinance.data.db.FindingStatus
import am.myfinance.data.repo.RecurringRepository
import am.myfinance.data.repo.TransactionFilter
import am.myfinance.data.repo.TransactionQueryRepository
import am.myfinance.data.repo.ValidationException
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

class ScriptedLlm(private val reply: (LlmRequest) -> String) : LlmClient {
    val requests = mutableListOf<LlmRequest>()
    override val kind = LlmClient.Kind.CLOUD
    override suspend fun isAvailable() = true
    override suspend fun generate(request: LlmRequest): LlmResponse { requests += request; return LlmResponse(reply(request), 500, 100) }
}

@RunWith(RobolectricTestRunner::class)
class AiWorkflowTest {
    private suspend fun env(llm: LlmClient?, ai: AiSettings = AiSettings(enabled = true, cloudEnabled = true, dataSharingConsent = true, paidTierConfirmed = true)): Pair<TestEnv, AiRepository> {
        val e = TestEnv.inMemory(); e.setup()
        e.settings.putAi(ai)
        val gw = AiGateway(RoomAiStore(e.db, e.settings, e.clock), llm, null, today = { LocalDate.of(2026, 11, 15) })
        return e to AiRepository(e.db, gw, e.settings, e.service, RecurringRepository(e.db, e.settings, e.writer, e.clock), e.writer, e.clock)
    }

    private val auditReply = { _: LlmRequest ->
        """{"findings":[{"transactionRef":"T1","issue":"INCORRECT_CATEGORY","suggestedField":"CATEGORY","suggestedValue":"Groceries",
           "explanation":"Supermarket chain","confidence":90,"severity":"LOW","recommendedAction":"CHANGE_CATEGORY"},
           {"transactionRef":"T1","issue":"SUSPICIOUS_AMOUNT","suggestedField":"AMOUNT","suggestedValue":"1","explanation":"x","confidence":90,"severity":"LOW","recommendedAction":"VERIFY_AMOUNT"}]}"""
    }

    @Test fun `audit stores validated suggestions without modifying transactions`() = runTest {
        val llm = ScriptedLlm(auditReply)
        val (e, ai) = env(llm)
        e.notify(BANK, null, "Purchase 5,000 AMD, ACME FOODS, card *1234", at(9, 0))
        val before = e.db.transactions().all().single()
        val out = ai.runAudit("TEST")
        assertThat(out.findings).isEqualTo(1)
        assertThat(out.rejected).isEqualTo(1) // AMOUNT change attempt rejected by validation
        assertThat(e.db.transactions().all().single()).isEqualTo(before) // nothing changed silently
        // privacy: no card digits or bank package in the request
        val sent = llm.requests.single().user
        assertThat(sent).doesNotContain("1234")
        assertThat(sent).doesNotContain(BANK)
        // unchanged transactions are not re-sent
        ai.runAudit("TEST2")
        assertThat(llm.requests).hasSize(1)
    }

    @Test fun `accepting applies through validated service and is logged`() = runTest {
        val (e, ai) = env(ScriptedLlm(auditReply))
        e.notify(BANK, null, "Purchase 5,000 AMD, ACME FOODS, card *1234", at(9, 0))
        ai.runAudit("TEST")
        val f = ai.openFindings.first().single()
        ai.accept(f.id)
        val t = e.db.transactions().all().single()
        assertThat(t.categoryId).isEqualTo(e.db.categories().bySystemKey("groceries")!!.id)
        assertThat(e.db.auditLog().forTransaction(t.id).map { it.changeType }).containsAtLeast("CATEGORY_CHANGED", "AI_ACCEPTED")
        assertThrows(ValidationException::class.java) { kotlinx.coroutines.runBlocking { ai.accept(f.id) } }
    }

    @Test fun `rejecting leaves data unchanged and is logged`() = runTest {
        val (e, ai) = env(ScriptedLlm(auditReply))
        e.notify(BANK, null, "Purchase 5,000 AMD, ACME FOODS, card *1234", at(9, 0))
        ai.runAudit("TEST")
        val f = ai.openFindings.first().single()
        ai.reject(f.id)
        assertThat(e.db.ai().finding(f.id)!!.status).isEqualTo(FindingStatus.REJECTED)
        assertThat(e.db.transactions().all().single().categoryId).isNull()
        assertThat(e.db.auditLog().forTransaction(f.transactionId).map { it.changeType }).contains("AI_REJECTED")
    }

    @Test fun `edited suggestion with nonexistent category is refused`() = runTest {
        val (e, ai) = env(ScriptedLlm(auditReply))
        e.notify(BANK, null, "Purchase 5,000 AMD, ACME FOODS, card *1234", at(9, 0))
        ai.runAudit("TEST")
        val f = ai.openFindings.first().single()
        assertThrows(ValidationException::class.java) { kotlinx.coroutines.runBlocking { ai.accept(f.id, editedValue = "Casino") } }
        ai.accept(f.id, editedValue = "Restaurants and Cafes")
        assertThat(e.db.transactions().all().single().categoryId).isEqualTo(e.db.categories().bySystemKey("restaurants")!!.id)
    }

    @Test fun `ai duplicate suggestion cannot merge different amounts`() = runTest {
        val (e, ai) = env(ScriptedLlm { """{"findings":[{"transactionRef":"T2","issue":"POSSIBLE_DUPLICATE","relatedRef":"T1","explanation":"dup","confidence":80,"severity":"MEDIUM","recommendedAction":"REVIEW_DUPLICATE"}]}""" })
        e.notify(BANK, null, "Purchase 5,000 AMD, SAS, card *1234", at(9, 0))
        e.notify(BANK, null, "Purchase 6,000 AMD, SAS, card *1234", at(9, 5))
        ai.runAudit("TEST")
        val f = ai.openFindings.first().first { it.issue == "POSSIBLE_DUPLICATE" && it.engine == "AI" }
        assertThrows(ValidationException::class.java) { kotlinx.coroutines.runBlocking { ai.accept(f.id) } }
        assertThat(e.db.transactions().count()).isEqualTo(2)
    }

    @Test fun `local checks run without AI and AI failures are recorded not fatal`() = runTest {
        val (e, ai) = env(ScriptedLlm { throw am.myfinance.ai.AiException.Timeout("timeout") })
        e.notify(BANK, null, "Purchase 4,990 AMD, NETFLIX, card *1234", at(9, 0))
        e.notify(BANK, null, "Purchase 4,990 AMD, NETFLIX, card *1234", at(10, 0))
        val out = ai.runAudit("TEST")
        assertThat(out.error).contains("timeout")
        assertThat(ai.openFindings.first().map { it.engine }).contains("LOCAL")
    }

    @Test fun `disabled AI never calls the model`() = runTest {
        val llm = ScriptedLlm(auditReply)
        val (e, ai) = env(llm, AiSettings())
        e.notify(BANK, null, "Purchase 5,000 AMD, ACME FOODS, card *1234", at(9, 0))
        ai.runAudit("TEST")
        assertThat(llm.requests).isEmpty()
    }

    @Test fun `assistant numbers come from the database`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        e.clock.t = System.currentTimeMillis()
        val now = System.currentTimeMillis()
        e.service.addManual(am.myfinance.data.repo.ManualTransaction(java.math.BigDecimal("12500"), "AMD", "SAS", now, am.myfinance.domain.model.TransactionType.EXPENSE))
        val tools = FinanceToolsImpl(e.db, e.stats, e.settings)
        val r = tools.execute(ToolCall(Tool.CATEGORY_SPENDING, mapOf("period" to "this_month", "category" to "Groceries")))
        assertThat(r.facts).contains("12500")
        val answer = Assistant(tools, null).ask("How much did I spend on groceries this month?")
        assertThat(answer.text).contains("12,500")
    }
}

@RunWith(RobolectricTestRunner::class)
class SearchAndPerformanceTest {
    @Test fun `search by merchant amount and filters`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        e.notify(BANK, null, "Purchase 5,500 AMD, SAS SUPERMARKET, card *1234", at(9, 0))
        e.notify(BANK, null, "Purchase 2,000 AMD, YANDEX GO, card *1234", at(10, 0))
        val q = TransactionQueryRepository(e.db)
        assertThat(q.list(TransactionFilter(text = "sas")).map { it.merchantRaw }).containsExactly("SAS SUPERMARKET")
        assertThat(q.list(TransactionFilter(text = "ՍԱՍ")).map { it.merchantRaw }).containsExactly("SAS SUPERMARKET") // Armenian query, normalized key
        assertThat(q.list(TransactionFilter(text = "2000")).map { it.merchantRaw }).containsExactly("YANDEX GO")
        assertThat(q.list(TransactionFilter(categoryIds = setOf(e.db.categories().bySystemKey("transportation")!!.id)))).hasSize(1)
        assertThat(q.list(TransactionFilter(sort = am.myfinance.data.repo.SortOrder.AMOUNT_ASC)).first().merchantRaw).isEqualTo("YANDEX GO")
        assertThat(q.list(TransactionFilter(text = "x'); DROP TABLE transactions;--"))).isEmpty()
        assertThat(e.db.transactions().count()).isEqualTo(2)
    }

    @Test fun `15 statistics over 100k transactions stay fast`() = runTest {
        val e = TestEnv.inMemory(); e.setup()
        val base = e.db.transactions().all()
        val template = run {
            e.notify(BANK, null, "Purchase 1,000 AMD, SAS, card *1234", at(9, 0)); e.db.transactions().all().single()
        }
        val start = at(0, 0, day = 1, month = 1) - 365L * 86_400_000
        val rows = (1..100_000).map { i ->
            template.copy(id = 0, amountMinor = (i % 500 + 1) * 100L, primaryAmountMinor = (i % 500 + 1) * 100L, occurredAt = start + i * 600_000L, merchantKey = "m${i % 300}", merchantRaw = "M${i % 300}")
        }
        rows.chunked(5000).forEach { e.db.transactions().insertAll(it) }
        assertThat(base).isEmpty()
        val year = am.myfinance.core.time.DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        val t0 = System.nanoTime()
        e.stats.totals(year); e.stats.byCategory(year); e.stats.byMerchant(year); e.stats.daily(year)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("100k aggregation ms=$ms")
        assertThat(ms).isLessThan(5000)
        val t1 = System.nanoTime()
        val page = TransactionQueryRepository(e.db).list(TransactionFilter(), 50)
        assertThat(page).hasSize(50)
        assertThat((System.nanoTime() - t1) / 1_000_000).isLessThan(2000)
    }
}
