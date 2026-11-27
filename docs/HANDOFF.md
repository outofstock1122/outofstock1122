# Handoff — continuing MyFinance in a new session

## State (v1.1.11, versionCode 15)
- Branch `claude/brave-newton-cyp9vz`. All tests pass (`./gradlew test`), debug + signed release APKs build.
- Read first: README.md, docs/TECHNICAL.md, docs/FINANCIAL_RULES.md, docs/ACCEPTANCE.md, docs/DEVELOPMENT_LOG.md.
- User: Galaxy S26 Ultra, One UI, Armenia (AMD, Asia/Yerevan). Speaks Russian; wants Armenian UI fully localized.

## Environment setup (cloud container)
- JDK 21, Gradle 8.14.3 wrapper. Android SDK at /opt/android-sdk (platform 35, build-tools 35.0.0) — installed by the
  environment setup script; `local.properties` = `sdk.dir=/opt/android-sdk`.
- Maven Central is rate-limited here; settings.gradle.kts lists Google's Central mirror first. Robolectric uses the same
  mirror via `robolectric.dependency.repo.url` (see module build files).
- No emulator (no KVM). Runtime UI is verified with Robolectric screenshots: `./gradlew :app:testDebugUnitTest --tests '*AppSmokeTest*'`
  writes docs/screenshots/*.png (light, dark, Armenian `hy-*`). Look at them after UI changes.

## Release signing
- Release key is NOT in the repo. The user has `myfinance-release.jks` + `keystore.properties` (sent earlier).
  Ask the user to upload both; put them in the project root (both git-ignored; set `storeFile=myfinance-release.jks`).
  Every update MUST be signed with this key (installs over existing data). Bump versionCode/versionName in app/build.gradle.kts.

## Localization
- UI strings are English templates wrapped with `tr("…", args)` (core/i18n). Translations are generated:
  `python3 tools/i18n/gen.py tools/i18n` → core/src/main/kotlin/am/myfinance/core/i18n/Translations.kt.
  Add new strings to tools/i18n/extra.txt as `English ||| Armenian ||| Russian` (placeholders `%1$s`, literal % = `%%`).
- `tools/i18n/wrap.py` auto-wraps literals (writes keys2.json); it skips text already in tr().
- Android resources (values-hy, values-ru) hold nav labels, categories, groups, notifications.

## RESOLVED (2026-11-27): Ameria notifications not creating transactions
User confirmed on v1.1.6: Ameria transactions are now added. Fix path: install v1.1.6 (auto-rebind of the
NotificationListenerService on app start + dashboard "not working — tap to fix" row), toggle notification access /
reboot, My Ameria enabled in Monitored apps. Exact single cause not isolated (rebind vs. Monitored apps), so keep the
v1.1.5/1.1.6 diagnostics. Known real Ameria formats (covered by ParserTest / AcceptanceTest):
- title "Կատարված է", text "1500 AMD փոխանցումը քարտին կատարվել է" (status message, generic parser → TRANSFER_OUT)
- title "ԱՐՔԱ գործարքներ", text "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 28.11.2026 01:39 …" (ArcaPipeParser)
If it regresses: ask for Settings → Parser diagnostics → Check → "Check notifications in the shade" screenshot.

## RESOLVED: crash on transaction detail scroll (v1.1.9)
Duplicate LazyColumn keys (source id == history id). Rule: when one LazyColumn has several items() blocks, prefix keys.
For future crashes ask the user for Settings → "Send diagnostic report" (CrashLog.kt, v1.1.8+).

## AI: user uses CLOUD ONLY (model gemini-4-hydrogen, paid key)
1.1.10 report: cloud OK but slow (thinking) → 30 s timeout. 1.1.11: 60 s timeout, thinkingLevel=low with auto-fallback,
"Check connection" in AI settings. If still slow/failing, ask for a diagnostic report (look for "ai CLOUD" lines).

## NEXT SESSION (user's plan)
Review real transactions together and add parsers/templates for more notification formats (user will send samples).
Release key files are NOT in a fresh container — ask the user to upload myfinance-release.jks + keystore.properties again.

## Other notes / backlog
- Gmail/e-mail apps and SMS apps only read allowed senders (Monitored apps → app → senders).
- Ideas: dedicated Ameria/ACBA/Ardshin parsers once more samples arrive; translate AI answers; Room migration tests for schema v2.
