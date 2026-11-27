# Acceptance criteria — verification

| # | Criterion | Verified by |
|---|---|---|
| 1 | Wallet + bank notification of one purchase → one expense | `data/AcceptanceTest: 1 wallet plus bank…`, `domain/ReconciliationEngineTest: acceptance 1`, `app/AppSmokeTest` (UI shows 103,290 ֏ with SAS counted once, "2 sources") |
| 2 | Two identical purchases stay two | `AcceptanceTest: 2…`, `ReconciliationEngineTest: two identical purchases each reported by wallet and bank…` |
| 3 | Delayed bank notification matched | `AcceptanceTest: 3…` (1 h 45 min delay, RU text), engine tests incl. stated-time case |
| 4 | Cancelled payment not counted | `AcceptanceTest: 4…`, `AccountingRulesTest: acceptance 4` |
| 5 | Full refund offsets purchase | `AcceptanceTest: 5 … and 6 …` (net 0, status FULLY_REFUNDED, category breakdown nets out) |
| 6 | Partial refund reduces net | same test (20,000 − 5,000 = 15,000; PARTIALLY_REFUNDED; original amount preserved) |
| 7 | Internal transfer not counted | `AcceptanceTest: 7…` (auto-link between own cards), `AccountingRulesTest: acceptance 7` |
| 8 | Manual correction remembered per scope | `AcceptanceTest: 8 and 9…` (FUTURE rule applies to next transaction), `CategorizationTest` |
| 9 | No silent historical changes | same tests: CURRENT/FUTURE leave history, SIMILAR keeps manual ones, ALL requires preview |
| 10 | Monthly/yearly stats correct after edits | `AcceptanceTest: 10…` (amount, date, exclusion edits) |
| 11 | Survives restart / reboot | `AcceptanceTest: 11…` (file DB closed & reopened); listener rebinding is system-managed (see TECHNICAL.md) — physical reboot not testable here |
| 12 | Backup & restore preserve records & rules | `backup/BackupTest: 12…`, wrong password/corruption rejection, failed restore leaves data intact |
| 13 | Works offline | No network used except optional cloud AI; `GatewayTest: offline or disabled AI…`, `AiWorkflowTest: disabled AI never calls the model` |
| 14 | Parse failures visible, no bad transactions | `AcceptanceTest: 14…`, `ParserTest: financial message without amount fails visibly`, Parser diagnostics screen |
| 15 | Large histories stay responsive | `SearchAndPerformanceTest: 15…` — 100,000 transactions: totals + category + merchant + daily aggregates in ~110 ms; first page of list < 2 s (Robolectric/JVM); UI uses Paging 3 |

AI section (K): `ai/AiTest` (validation, grounding, timeouts, budget, cache, offline), `data/AiWorkflowTest` (accept/reject/edit, privacy of payload, no silent modification, invalid duplicate merge refused).
