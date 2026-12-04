# Development log

## Environment (Stage 1)
Linux build container, JDK 21, Gradle 8.14.3, Android SDK platform 35 + build-tools 35.0.0 (installed during setup),
AGP 8.7.3, Kotlin 2.0.21, KSP, Compose BOM 2024.12, Room 2.6.1, Hilt 2.53.1. No emulator/physical device available
(no KVM) → runtime verified with Robolectric (real Application, Hilt, Room, Compose UI rendered to screenshots).
Maven Central rate-limited this environment; Google's official Central mirror is listed first in `settings.gradle.kts`.

## Completed (all stages)
- Core money/currency/normalization; domain accounting & reconciliation engine
- Notification parsers (Google Wallet, Samsung Wallet, generic EN/RU/HY bank & SMS, user regex templates), OTP filter,
  NotificationListenerService with monitored-app selection, SMS sender allow-list, diagnostics & test playground
- Deduplication with confidence scores, review queue, manual merge/separate, audit trail
- Categorization (rules, merchant defaults, learned history, offline EN/RU/HY dictionary), correction scopes with preview
- Transactions: list (paging, search, filters, sort), detail, add/edit, refunds, reversals, transfers, exclusion, history
- Dashboard, financial calendar, analytics & reports with period comparison, CSV/XLSX export
- Budgets with alerts, recurring payment detection, expense groups, cards, merchants, exchange rates
- Data quality center; backups (manual/automatic, encrypted, folder copy, verified, atomic restore with safety copy)
- Security: biometric lock, Keystore secrets, privacy controls, delete-all
- Optional AI: Gemini cloud + Gemini Nano on-device, consent & paid-tier gates, audits, category suggestions,
  findings approval workflow, grounded assistant, cost tracking/limits
- Localization: EN/RU/HY for navigation, dashboard, categories, groups, notifications; per-app language (Android 13+)

## Test results (final run)
125 tests, 0 failures: core 10, domain 27, notifications 16, categorization 8, analytics 7, ai 23, data 27, security 2,
backup 4, app end-to-end UI 1. Debug and signed release APKs build.

## Known limitations / honest notes
1. **Bank notification formats**: real formats of Armenian banking apps were not available. The generic parser handles
   common EN/RU/HY patterns and was tested on realistic synthetic samples; your banks may need a custom parser
   (Parser diagnostics → Custom parsers) or a built-in one added from real samples.
2. Google Wallet notification text varies by version/locale; parser handles "amount with card ••1234" style.
3. Detailed screens (settings sub-pages, dialogs) are English-only so far; strings for them still need extracting.
4. Not run on a physical S26 Ultra; screen sizes verified at 412×915 dp under Robolectric. On-device AI availability and
   One UI battery behaviour must be confirmed on the phone.
5. The release build is R8-minified; it builds and is signed, but minified runtime was not exercised by automated tests
   (keep rules are in `app/proguard-rules.pro`). If anything misbehaves, use the debug APK and report it.
6. Daily buckets use the zone offset at period start (exact for Asia/Yerevan; ±1 h near DST changes in other zones).
7. Cross-currency internal transfers must be linked manually.
8. Loan principal/interest split is stored only if notifications provide it (none of the tested formats do).

## Next steps
Collect real notification samples from your banks → add dedicated parsers; extract remaining strings for RU/HY;
on-device verification on the S26 Ultra; add Room migration tests when schema v2 is introduced.

## 2026-11-27 — Ameria issue resolved
User confirmed on v1.1.6 that My Ameria notifications now create transactions (after listener rebind fix).

## 2026-11-27 — v1.1.7 (versionCode 11)
User reports the app "closes by itself". Added local crash diagnostics (CrashLog: uncaught exception file + ApplicationExitInfo + event log) shown in Parser diagnostics → Check → "If the app closes by itself" with Copy. Automatic listener recovery on start no longer toggles the component state (only requestRebind); the toggle stays on explicit user taps. Ameria parsing confirmed correct on device (1000 status+ArCa merged, 1500 status separate).

## 2026-11-28 — v1.1.8 (versionCode 12): log collector
User hit a background crash ("MyFinance closed because this app has a bug") on 1.1.7. Added CrashLog as a full local log collector: app log file (screens, activity lifecycle, listener connect/disconnect, per-notification result TYPE only, errors, trim-memory), uncaught exception file, ApplicationExitInfo with ANR/native traces, own-uid logcat. "Send diagnostic report" (FileProvider + share sheet) in Settings → Payment detection, in Parser diagnostics → Check, and a dashboard alert after a crash/ANR. CrashLog installed before Hilt injection. App start-up coroutine scope now has a CoroutineExceptionHandler and each step is runCatching (previously an exception there would crash the process). Crash root cause still unknown — ask the user for the report from 1.1.8.

## 2026-11-28 — v1.1.9 (versionCode 13): crash fix
Root cause of "app closes": TransactionDetailScreen LazyColumn used raw ids as keys for both notification sources and history rows; when a source id equalled a history id (e.g. 3) Compose threw IllegalArgumentException "Key 3 was already used" on scroll to the bottom. Keys are now prefixed (src-/hist-). Same hardening in Data quality (transfer-/issue-) and the shade check (index-based keys; two notifications from one app with the same post time and title would collide). Found via the 1.1.7 crash log.

## 2026-11-28 — v1.1.10 (versionCode 14): AI diagnostics
User: "AI seems not to work". The 1.1.9 report had no AI info. Added: LoggingLlmClient wraps both engines (availability changes, duration, errors — never prompts/answers); on-device checkStatus/getClient/download errors logged and shown in AI settings ("Not available (reason)"); engine selection + AI settings flags logged; assistant errors/fallback warnings logged. Assistant no longer hides engine errors behind "Invalid plan" (only JSON decode errors become InvalidResponse); stripFences also extracts the JSON object from surrounding prose (Gemini Nano). Notification results in the app log use readable names (R8 had obfuscated class names). Waiting for a report after the user tries the AI.

## 2026-11-28 — v1.1.11 (versionCode 15): cloud AI speed
Report from 1.1.10: cloud works (key/consent/paid OK, model gemini-4-hydrogen), plan request 8.4 s, wording request timed out at 30 s → local fallback. Cause: model thinking time. Fixes: timeout 60 s; thinking headroom +2048 output tokens; 2.5-flash gets thinkingBudget=0; other models get thinkingLevel=low, and if the API rejects it (400 mentioning thinking) the request is retried once without it and the model is remembered. Thought parts filtered out; empty answers report finishReason; HTTP errors include Google error message. AI settings: "Check connection" (lists models for the key, tests one tiny request, model chips) and "Use cloud only". User will use cloud AI only.

## 2026-11-28 — v1.2.0 (versionCode 16): budget import from Excel/CSV
Budgets → Import (top-bar icon / empty-state button). BudgetSheetReader parses .xlsx without libraries (zip + DOM, shared
strings, cached formula values, first sheet with a Category+Plan header, income row above the header) and CSV.
BudgetImportPlanner: exact category name → RU/EN/HY keyword rules (children/loans exclusive) → new category; lines of one
category are summed (e.g. several loans → one Loans budget), two-category lines split evenly, savings / "left on card"
lines skipped. Preview dialog before applying; existing monthly budgets of the same category are updated, not duplicated;
optional overall budget. java.util.regex `\b` is ASCII-only, so keyword rules use letter look-arounds.
The user's own spreadsheet is personal data: it was checked locally only and is NOT in the repo (tests use invented numbers).

## 2026-11-28 — v1.2.1 (versionCode 17)
Budget import: English wording rules (left on the card / pays down → skipped; car insurance/repair → car maintenance). User wanted the family budget spreadsheet in English; translated copy provided to the user (not stored in the repo).

## 2026-11-29 — v1.2.2 (versionCode 18): same-app twin notifications
Report: My Ameria posted two notifications for one card purchase in the same second; the first merged with Google
Wallet, the second became a separate transaction (same-app rule "two identical purchases stay two", and the exact-repeat
check required an equal notification key). ReconciliationConfig.twinWindowMs = 60 s: same app + same text within it →
ExactRepeat regardless of key; same app + same format + matching amount/merchant/card within it → PossibleDuplicate
(review, not counted) instead of a new purchase. Two identical purchases minutes apart still stay separate.

## 2026-11-30 — v1.2.3 (versionCode 19): daily average over tracked days
"Avg. per day" divided by every day of the month (incl. days before install and days still to come). PeriodTotals now has
trackedDays = days from max(range start, tracking start) to min(range end, today); tracking start = earlier of the install
day (stored once in settings `stats.trackingStartDay` from firstInstallTime) and the first stored transaction. Used by
the dashboard tile (subtitle shows the day count), Analytics avg per day/week and the assistant's averagePerDay.

## 2026-12-01 — v1.2.4 (versionCode 20): bank SMS from a non-allowed sender
Evocabank SMS ("Code: N - payment at MERCHANT. Card ****1234. Amount: 13,300.00 AMD.") parses fine with generic_bank
(regression test added); it was dropped because SMS/e-mail apps only read allowed senders. Now, when a messaging app
delivers a message from a non-allowed sender whose NAME looks like a bank (same hint list as unmonitored apps; content
is not read), the dashboard shows "messages from X are ignored — tap to read": it adds the sender to the app's allowed
list and re-checks the notification shade so a payment still there is recorded.

## 2026-12-04 — v1.3.0 (versionCode 21): export for AI analysis
Analytics → ✨ (or Export menu → "Send to AI for analysis"): AiExportBuilder (data/export) writes one Markdown document
for the selected period — ready prompt, summary (tracked days, income/expenses/net/avg), budgets (if the period
includes today), categories with shares, groups, top merchants, months, confirmed recurring payments and the
transaction table (optional notes). No card digits, notification texts or bank app names. Shared as a .md file via the
share sheet (Claude / ChatGPT / Gemini apps) or copied to the clipboard.

## 2026-12-04 — v1.3.1 (versionCode 22)
AI export: a calendar month/year is compared with the previous calendar month/year (was "same number of days before", giving 31.10–30.11); warns when the previous period was only partly tracked; tracked-days line only when fewer than the period.

## 2026-12-04 — v1.4.0 (versionCode 23): planning features from the first AI analysis
- Reserve budgets (sinking funds): monthly budget switch "Reserve (carry over)"; stored in settings `budget.reserve.<id>`
  = first month (YearMonth). BudgetRepository.status adds the leftover (limit − spent) of each month since then to the
  current limit (overspending reduces it). Card shows "Reserve · carried over". Import marks "(резерв/reserve)" lines.
- Budgets screen: "This month's plan" card — income, planned (sum of category budgets; overall only if none), spending
  outside budgets, what should remain (→ credit line / savings), spent so far.
- "Spending without a budget this month" list with one-tap budget creation (limit rounded up to 5,000).
