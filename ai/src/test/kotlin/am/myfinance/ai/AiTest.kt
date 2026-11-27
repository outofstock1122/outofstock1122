package am.myfinance.ai

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class FakeStore(var s: AiSettings) : AiStore {
    var u: UsageState? = null
    val cache = mutableMapOf<String, String>()
    override suspend fun settings() = s
    override suspend fun setDisabledByBudget(disabled: Boolean) { s = s.copy(disabledByBudget = disabled) }
    override suspend fun usage() = u
    override suspend fun saveUsage(state: UsageState) { u = state }
    override suspend fun cached(key: String) = cache[key]
    override suspend fun putCache(key: String, value: String) { cache[key] = value }
}

class FakeLlm(private val replies: MutableList<String>, val fail: AiException? = null) : LlmClient {
    var calls = 0
    override val kind = LlmClient.Kind.CLOUD
    override suspend fun isAvailable() = true
    override suspend fun generate(request: LlmRequest): LlmResponse {
        calls++
        fail?.let { throw it }
        return LlmResponse(replies.removeAt(0), 1000, 200)
    }
}

class FakeTools : FinanceTools {
    val executed = mutableListOf<ToolCall>()
    override suspend fun execute(call: ToolCall): ToolResult {
        executed += call
        return ToolResult(call.tool, """{"total":"125000","count":"14"}""", setOf("125000", "14"), "Groceries this month: 125,000 ֏ in 14 transactions")
    }
}

val READY = AiSettings(enabled = true, cloudEnabled = true, dataSharingConsent = true, paidTierConfirmed = true)

class ValidatorTest {
    private val refs = RefMap().apply { refFor(101); refFor(102) }
    private val v = ResponseValidator(refs, setOf("Groceries", "Restaurants and Cafes"), setOf("EXPENSE", "INTERNAL_TRANSFER"))

    @Test fun `valid category correction finding is accepted and mapped to local id`() {
        val r = v.audit("""{"findings":[{"transactionRef":"T1","issue":"INCORRECT_CATEGORY","suggestedField":"CATEGORY","suggestedValue":"Groceries",
            "explanation":"SAS is a supermarket","confidence":88,"severity":"LOW","recommendedAction":"CHANGE_CATEGORY"}]}""")
        assertThat(r.accepted.single().transactionId).isEqualTo(101)
        assertThat(r.rejected).isEmpty()
    }

    @Test fun `duplicate finding requires a related transaction`() {
        val ok = v.audit("""{"findings":[{"transactionRef":"T2","issue":"POSSIBLE_DUPLICATE","relatedRef":"T1","explanation":"same","confidence":70,"severity":"MEDIUM","recommendedAction":"REVIEW_DUPLICATE"}]}""")
        assertThat(ok.accepted.single().relatedTransactionId).isEqualTo(101)
        val bad = v.audit("""{"findings":[{"transactionRef":"T2","issue":"POSSIBLE_DUPLICATE","explanation":"same","confidence":70,"severity":"MEDIUM","recommendedAction":"REVIEW_DUPLICATE"}]}""")
        assertThat(bad.accepted).isEmpty()
    }

    @Test fun `forbidden fields unknown refs and invented categories are rejected`() {
        val r = v.audit("""{"findings":[
            {"transactionRef":"T1","issue":"SUSPICIOUS_AMOUNT","suggestedField":"AMOUNT","suggestedValue":"100","explanation":"x","confidence":50,"severity":"LOW","recommendedAction":"VERIFY_AMOUNT"},
            {"transactionRef":"T9","issue":"INCORRECT_CATEGORY","suggestedField":"CATEGORY","suggestedValue":"Groceries","explanation":"x","confidence":50,"severity":"LOW","recommendedAction":"CHANGE_CATEGORY"},
            {"transactionRef":"T1","issue":"INCORRECT_CATEGORY","suggestedField":"CATEGORY","suggestedValue":"Gambling","explanation":"x","confidence":50,"severity":"LOW","recommendedAction":"CHANGE_CATEGORY"},
            {"transactionRef":"T1","issue":"INCORRECT_TYPE","suggestedField":"TYPE","suggestedValue":"EXPENSE","explanation":"x","confidence":150,"severity":"LOW","recommendedAction":"CHANGE_TYPE"}]}""")
        assertThat(r.accepted).isEmpty()
        assertThat(r.rejected).hasSize(4)
    }

    @Test fun `malformed json throws invalid response`() {
        assertThrows(AiException.InvalidResponse::class.java) { v.audit("Sure! Here are the findings: ...") }
        assertThrows(AiException.InvalidResponse::class.java) { v.audit("""{"findings":[{"transactionRef":"T1"}]}""") }
    }

    @Test fun `code fences are tolerated`() {
        assertThat(v.audit("```json\n{\"findings\":[]}\n```").accepted).isEmpty()
    }

    @Test fun `category suggestions validated`() {
        val r = v.categories("""{"suggestions":[{"transactionRef":"T1","category":"Groceries","confidence":82,"explanation":"supermarket"},
            {"transactionRef":"T2","category":"Crypto","confidence":90,"explanation":"?"}]}""")
        assertThat(r.accepted.map { it.first }).containsExactly(101L)
        assertThat(r.rejected).hasSize(1)
    }
}

class PrivacyTest {
    @Test fun `sanitizer removes card account phone and email`() {
        assertThat(Sanitizer.clean("SAS 4111111111111111 john@x.com +374 91 123456")).isEqualTo("SAS # [email] [phone]")
    }

    @Test fun `anonymized transaction has no card or bank fields`() {
        val names = AiTransaction::class.java.declaredFields.map { it.name.lowercase() }
        assertThat(names.none { it.contains("card") || it.contains("bank") || it.contains("package") || it.contains("notification") }).isTrue()
    }

    @Test fun `cloud is blocked until consent and paid tier confirmed`() {
        assertThat(AiSettings(enabled = true, cloudEnabled = true).cloudAllowed).isFalse()
        assertThat(AiSettings(enabled = true, cloudEnabled = true, dataSharingConsent = true).cloudAllowed).isFalse()
        assertThat(READY.cloudAllowed).isTrue()
        assertThat(AiSettings().enabled).isFalse()
    }
}

class GatewayTest {
    @Test fun `offline or disabled AI makes the assistant answer locally`() = runTest {
        val tools = FakeTools()
        val gw = AiGateway(FakeStore(AiSettings()), FakeLlm(mutableListOf()), null)
        val a = Assistant(tools, gw).ask("How much did I spend on groceries this month?")
        assertThat(a.aiWorded).isFalse()
        assertThat(tools.executed.single().tool).isEqualTo(Tool.CATEGORY_SPENDING)
        assertThat(tools.executed.single().args).containsEntry("category", "Groceries")
        assertThat(a.text).contains("125,000")
    }

    @Test fun `grounded ai answer is shown`() = runTest {
        val llm = FakeLlm(mutableListOf(
            """{"calls":[{"tool":"CATEGORY_SPENDING","args":{"period":"this_month","category":"Groceries"}}]}""",
            """{"answer":"You spent 125,000 AMD on groceries in 14 purchases."}""",
        ))
        val a = Assistant(FakeTools(), AiGateway(FakeStore(READY), llm, null)).ask("groceries?")
        assertThat(a.aiWorded).isTrue()
    }

    @Test fun `hallucinated numbers are rejected in favour of verified data`() = runTest {
        val llm = FakeLlm(mutableListOf(
            """{"calls":[{"tool":"SPENDING_SUMMARY","args":{"period":"this_month"}}]}""",
            """{"answer":"You spent 310,000 AMD this month."}""",
        ))
        val a = Assistant(FakeTools(), AiGateway(FakeStore(READY), llm, null)).ask("how much?")
        assertThat(a.aiWorded).isFalse()
        assertThat(a.warning).contains("310,000")
        assertThat(a.text).contains("125,000")
    }

    @Test fun `invalid tool or period from model is never executed`() = runTest {
        val tools = FakeTools()
        val llm = FakeLlm(mutableListOf("""{"calls":[{"tool":"DELETE_ALL","args":{}},{"tool":"SPENDING_SUMMARY","args":{"period":"1; DROP TABLE"}}]}"""))
        Assistant(tools, AiGateway(FakeStore(READY), llm, null)).ask("how much did I spend")
        assertThat(tools.executed.map { it.args["period"] }).containsExactly("this_month") // local fallback only
    }

    @Test fun `api failure falls back to local answer`() = runTest {
        val llm = FakeLlm(mutableListOf(), fail = AiException.Timeout("timeout"))
        val a = Assistant(FakeTools(), AiGateway(FakeStore(READY), llm, null)).ask("how much did I spend this month")
        assertThat(a.aiWorded).isFalse()
        assertThat(a.warning).contains("AI unavailable")
        assertThat(a.text).contains("125,000")
    }

    @Test fun `budget limit blocks requests and auto disables`() = runTest {
        val store = FakeStore(READY.copy(monthlyBudgetMicroUsd = 1_000))
        val gw = AiGateway(store, FakeLlm(mutableListOf("{}")), null, today = { LocalDate.of(2026, 11, 27) })
        assertThrows(AiException.BudgetExceeded::class.java) { kotlinx.coroutines.runBlocking { gw.request(LlmRequest("s", "u")) } }
        assertThat(store.s.disabledByBudget).isTrue()
        assertThat(gw.canUseAi()).isFalse()
    }

    @Test fun `budget pause lifts in a new month`() = runTest {
        val store = FakeStore(READY.copy(disabledByBudget = true))
        store.u = UsageState("2026-10", 3, "2026-10-31", 1, 1, 9_999_999)
        val gw = AiGateway(store, FakeLlm(mutableListOf()), null, today = { LocalDate.of(2026, 11, 1) })
        assertThat(gw.canUseAi()).isTrue()
    }

    @Test fun `daily request limit and token accounting`() = runTest {
        val store = FakeStore(READY.copy(dailyRequestLimit = 1))
        val gw = AiGateway(store, FakeLlm(mutableListOf("{\"a\":1}", "{\"b\":2}")), null, today = { LocalDate.of(2026, 11, 27) })
        gw.request(LlmRequest("s", "u1"))
        assertThat(store.u!!.inputTokens).isEqualTo(1000)
        assertThat(store.u!!.costMicroUsd).isEqualTo(UsageMeter.cost(READY, 1000, 200))
        assertThrows(AiException.RateLimited::class.java) { kotlinx.coroutines.runBlocking { gw.request(LlmRequest("s", "u2")) } }
    }

    @Test fun `identical requests are served from cache`() = runTest {
        val llm = FakeLlm(mutableListOf("{\"x\":1}"))
        val gw = AiGateway(FakeStore(READY), llm, null, today = { LocalDate.of(2026, 11, 27) })
        gw.request(LlmRequest("s", "same")); gw.request(LlmRequest("s", "same"))
        assertThat(llm.calls).isEqualTo(1)
    }
}

class CloudClientTest {
    private fun client(code: Int, body: String) = GeminiCloudClient({ READY }, { "test-key" }, transport = { _, h, _, _ ->
        assertThat(h["x-goog-api-key"]).isEqualTo("test-key"); code to body
    })

    @Test fun `thought parts are skipped, thinking headroom added, google error text surfaced`() = runTest {
        var sent = ""
        val c = GeminiCloudClient({ READY }, { "test-key" }, transport = { _, _, body, _ -> sent = body
            200 to """{"candidates":[{"content":{"parts":[{"text":"thinking...","thought":true},{"text":"{\"answer\":\"ok\"}"}]},"finishReason":"STOP"}]}""" })
        assertThat(c.generate(LlmRequest("s", "u", maxOutputTokens = 300)).text).isEqualTo("{\"answer\":\"ok\"}")
        assertThat(sent).contains("\"maxOutputTokens\":${300 + GeminiCloudClient.THINKING_HEADROOM}")
        val e = runCatching { client(404, """{"error":{"code":404,"message":"models/x is not found for API version v1beta"}}""").generate(LlmRequest("s", "u")) }.exceptionOrNull()
        assertThat(e?.message).contains("models/x is not found")
        val empty = runCatching { client(200, """{"candidates":[{"content":{"parts":[]},"finishReason":"MAX_TOKENS"}]}""").generate(LlmRequest("s", "u")) }.exceptionOrNull()
        assertThat(empty?.message).contains("MAX_TOKENS")
        assertThat(GeminiCloudClient.parseModelList("""{"models":[{"name":"models/gemini-x","supportedGenerationMethods":["generateContent"]},{"name":"models/embed","supportedGenerationMethods":["embedContent"]}]}""")).containsExactly("gemini-x")
        assertThat(ResponseValidator.stripFences("Sure! {\"a\":1} hope it helps")).isEqualTo("{\"a\":1}")
    }

    @Test fun `thinking level is sent to newer models and dropped once if rejected`() = runTest {
        val bodies = mutableListOf<String>()
        val c = GeminiCloudClient({ READY.copy(model = "gemini-test-nolevel") }, { "k" }, transport = { _, _, body, _ ->
            bodies += body
            if (body.contains("thinkingLevel")) 400 to """{"error":{"message":"Unknown name \"thinkingLevel\" at 'generation_config.thinking_config'"}}"""
            else 200 to """{"candidates":[{"content":{"parts":[{"text":"{}"}]}}]}"""
        })
        assertThat(c.generate(LlmRequest("s", "u")).text).isEqualTo("{}")
        assertThat(c.generate(LlmRequest("s", "u2")).text).isEqualTo("{}")
        assertThat(bodies.count { it.contains("thinkingLevel") }).isEqualTo(1)
        assertThat(bodies).hasSize(3)
    }

    @Test fun `parses gemini response and usage`() = runTest {
        val r = client(200, """{"candidates":[{"content":{"parts":[{"text":"{\"findings\":[]}"}]}}],"usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":5}}""")
            .generate(LlmRequest("s", "u"))
        assertThat(r.text).isEqualTo("{\"findings\":[]}")
        assertThat(r.inputTokens).isEqualTo(12)
    }

    @Test fun `http errors and blocked responses surface as AiException`() {
        assertThrows(AiException.RateLimited::class.java) { kotlinx.coroutines.runBlocking { client(429, "").generate(LlmRequest("s", "u")) } }
        assertThrows(AiException.Http::class.java) { kotlinx.coroutines.runBlocking { client(500, "").generate(LlmRequest("s", "u")) } }
        assertThrows(AiException.InvalidResponse::class.java) { kotlinx.coroutines.runBlocking { client(200, """{"promptFeedback":{}}""").generate(LlmRequest("s", "u")) } }
    }

    @Test fun `no request without permission`() {
        val c = GeminiCloudClient({ AiSettings(enabled = true, cloudEnabled = true) }, { "k" }, transport = { _, _, _, _ -> error("must not be called") })
        assertThrows(AiException.NotPermitted::class.java) { kotlinx.coroutines.runBlocking { c.generate(LlmRequest("s", "u")) } }
    }
}

class RouterAndAuditTest {
    @Test fun `natural language questions map to deterministic tools`() {
        fun t(q: String) = LocalIntentRouter.route(q).map { it.tool }
        assertThat(t("Compare this month with last month")).containsExactly(Tool.COMPARE_PERIODS)
        assertThat(t("Why did my expenses increase?")).containsExactly(Tool.COMPARE_PERIODS)
        assertThat(t("Find suspicious transactions")).containsExactly(Tool.SUSPICIOUS_TRANSACTIONS)
        assertThat(t("How much do I spend on my car annually?")).containsExactly(Tool.GROUP_SPENDING)
        assertThat(LocalIntentRouter.route("How much do I spend on my car annually?").single().args["period"]).isEqualTo("this_year")
        assertThat(t("What are my most expensive recurring payments?")).containsExactly(Tool.RECURRING_PAYMENTS)
        assertThat(t("Which categories are increasing?")).containsExactly(Tool.CATEGORY_TRENDS)
        assertThat(t("Where can I reduce expenses?")).contains(Tool.SPENDING_BY_CATEGORY)
        assertThat(t("How much do I spend on my child?")).containsExactly(Tool.GROUP_SPENDING)
        assertThat(t("Show my family spending trends")).contains(Tool.GROUP_SPENDING)
        assertThat(t("Сколько я потратил на продукты в этом месяце?")).containsExactly(Tool.CATEGORY_SPENDING)
    }

    @Test fun `audit skips unchanged transactions`() {
        val items = listOf(AuditItem(1, "a"), AuditItem(2, "b"), AuditItem(3, "c"))
        assertThat(AuditPlanner.select(items, mapOf(1L to "a", 2L to "old"), unresolved = setOf(3L))).containsExactly(2L, 3L)
        assertThat(AuditPlanner.select(items, mapOf(1L to "a", 2L to "b", 3L to "c"), emptySet())).isEmpty()
        assertThat(AuditPlanner.select(items, mapOf(1L to "a"), emptySet(), force = true)).hasSize(3)
        assertThat(AuditPlanner.batches((1L..95L).toList()).map { it.size }).containsExactly(40, 40, 15)
    }
}

class GroundingDatesTest {
    @Test fun `dates from the period labels are grounded but invented amounts are not`() {
        val payload = """{"periodA":"01.11.2026–30.11.2026","expensesA":"103290","periodB":"01.10.2026–31.10.2026","expensesB":"0"}"""
        val facts = NumberGrounding.numbersIn(payload).toSet() + setOf("103290")
        assertThat(NumberGrounding.ungrounded("From 01.11.2026 to 30.11.2026 you spent 103,290 AMD vs 0 in October.", facts)).isEmpty()
        assertThat(NumberGrounding.ungrounded("You spent 250,000 AMD.", facts)).containsExactly("250,000")
        assertThat(NumberGrounding.ungrounded("You spent 290,103 AMD.", facts + setOf("290"))).containsExactly("290,103")
    }
}
