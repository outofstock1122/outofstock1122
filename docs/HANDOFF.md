# Handoff — continuing MyFinance in a new session

## State (v1.1.6, versionCode 10)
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

## OPEN ISSUE (top priority)
v1.1.6 hypothesis: after APK updates Android/One UI keeps access ON but does not re-bind the listener. v1.1.6 auto-rebinds on app start (component toggle) and shows a dashboard "not working — tap to fix" row. If still failing, get the Check-tab screenshot.
User reports: My Ameria bank notifications do NOT create transactions. Known real formats (from user's screenshot):
- title "Կատարված է", text "1500 AMD փոխանցումը քարտին կատարվել է"  (status message, generic parser → TRANSFER_OUT)
- title "ԱՐՔԱ գործարքներ", text "C2C | 1,000.00 AMD | 4083***2876, | AMERIABANK API GATE, AM | 28.11.2026 01:39 …" (ArcaPipeParser)
Both formats are covered by tests (ParserTest, AcceptanceTest "ameria status plus arca…"). Root cause on the device is not
yet confirmed. Most likely: My Ameria not enabled in Monitored apps. v1.1.5 adds: dashboard prompt for unmonitored banking apps,
Parser diagnostics → "Check" tab (inspects the notification shade, shows per-notification result), listener status/reconnect,
last processing error, automatic re-parse of earlier failures. NEXT STEP: ask the user for a screenshot of
Settings → Parser diagnostics → Check → "Check notifications in the shade" while Ameria notifications are in the shade.
Also check the real package name of My Ameria from that screen.

## Other notes / backlog
- Gmail/e-mail apps and SMS apps only read allowed senders (Monitored apps → app → senders).
- Ideas: dedicated Ameria/ACBA/Ardshin parsers once more samples arrive; translate AI answers; Room migration tests for schema v2.
