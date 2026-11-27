# MyFinance

Offline-first, privacy-focused personal & family finance app for Android (optimized for Samsung Galaxy / One UI).
It reads payment notifications from the apps **you choose** (banking apps, Google/Samsung Wallet, bank SMS),
merges duplicate notifications of the same purchase, categorizes spending, and provides budgets, analytics,
a financial calendar, backups and an optional, strictly advisory Gemini AI assistant.

All financial data stays on the phone. No account, no cloud, no analytics.

| | |
|---|---|
| Language / UI | Kotlin, Jetpack Compose, Material 3 (light/dark/dynamic color) |
| Architecture | Multi-module Clean Architecture + MVVM, Hilt, Coroutines/Flow |
| Storage | Room/SQLite (WAL), exported schema, explicit migrations only |
| Background | NotificationListenerService, WorkManager |
| Min / target SDK | 29 (Android 10) / 35 |
| Tests | 125 unit/integration/UI tests (JUnit, Robolectric, Compose UI) |

## Documentation
- [User guide & installation](docs/USER_GUIDE.md)
- [Technical documentation](docs/TECHNICAL.md)
- [Financial calculation rules](docs/FINANCIAL_RULES.md)
- [Acceptance criteria verification](docs/ACCEPTANCE.md)
- [Development log, limitations, test results](docs/DEVELOPMENT_LOG.md)
- Screenshots (real renders from the end-to-end UI test): [docs/screenshots](docs/screenshots)

## Build
Requirements: JDK 17+ (21 tested), Android SDK platform 35 + build-tools 35.
```bash
./gradlew test               # all tests
./gradlew :app:assembleDebug # app/build/outputs/apk/debug/app-debug.apk  (id am.myfinance.debug)
./gradlew :app:assembleRelease
```
Release signing: create `keystore.properties` in the project root (git-ignored):
```
storeFile=/absolute/path/myfinance-release.jks
storePassword=...
keyAlias=myfinance
keyPassword=...
```
Without it, `assembleRelease` produces an unsigned APK. **Keep your keystore** — updates must be signed with the same key,
otherwise Android requires uninstalling (which deletes data; restore from a MyFinance backup in that case).
