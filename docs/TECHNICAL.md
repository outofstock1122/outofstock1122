# Technical documentation

## Modules
| Module | Type | Responsibility |
|---|---|---|
| `core` | Kotlin/JVM | Money, currency, amount parsing, merchant normalization (HY/RU→Latin), regional settings, periods |
| `domain` | Kotlin/JVM | Models, `AccountingRules`, `ReconciliationEngine` (deduplication, refund/reversal matching) |
| `notifications` | Kotlin/JVM | Parser API, Google/Samsung Wallet parsers, multilingual generic bank/SMS parser, user regex templates, OTP filter |
| `categorization` | Kotlin/JVM | Rule engine, keyword dictionary, learning from corrections, correction scope planner |
| `analytics` | Kotlin/JVM | Recurring detection, anomaly detection, budget evaluation, calendar outliers |
| `ai` | Kotlin/JVM | Gemini REST client, anonymizer, strict JSON schema validation, gateway (consent, budget, cache), grounded assistant |
| `data` | Android lib | Room DB (20 entities), DAOs, ingestion pipeline, transaction service, stats, repositories, AI audit workflow |
| `security` | Android lib | Android Keystore secret store, password-based AES-GCM |
| `backup` | Android lib | Backup format, atomic write, verified restore, CSV/XLSX export |
| `ui` | Android lib | Theme, components, Canvas charts |
| `app` | Application | DI, NotificationListenerService, WorkManager workers, Compose screens & navigation |

Pure-logic modules are plain JVM so business rules are tested fast and independent of Android.

## Ingestion pipeline (`data/.../ingest/IngestionService.kt`)
1. Listener drops any package not enabled by the user (content not read). SMS apps additionally require an allowed sender.
2. `ParserRegistry`: OTP/credential filter → app-specific parsers → user templates → generic parser.
   Outcomes: Parsed / NotFinancial (not stored) / Sensitive (not stored) / Failed (stored for diagnostics, no transaction).
3. Inside **one DB transaction**: insert raw notification (unique index makes re-delivery idempotent), reconcile, create or
   update the transaction, link the notification (single FK → a notification belongs to at most one transaction), audit log.
4. Events: review notifications, budget check.

## Deduplication (`ReconciliationEngine`)
Candidates: same amount & currency within ±max delay (default 6 h). Score (0–100):
amount+currency 30 · time (≤5 min 40, ≤30 min 25, ≤max 10) · merchant similarity (≥0.85 25, ≥0.5 10, unknown 0) ·
same card 15 · different source app 5. Hard disqualifiers: different card, different merchant (<0.5), opposite direction,
incompatible type, void candidate, candidate already has a *different* notification from the **same app**
(→ two identical purchases stay two), time beyond max delay. Pending→confirmed from the same bank is allowed.
≥80 with clear lead → merge; ≥50 → PossibleDuplicate (not counted, review queue); else new.
Every decision and score is stored in `raw_notifications.decisionLog` (shown in Parser diagnostics and transaction sources).

## Database
Room v1, schema exported to `data/schemas`. Indexes on time, (kind,time), (amount,currency,time), category, merchant,
card, group, dedup status, refund/reversal links. WAL journal. **No destructive migration fallback**: future schema changes
must add a `Migration` to `AppDatabase.MIGRATIONS` (tests can use the exported schemas with `MigrationTestHelper`).
Audit log has no FK so history survives deletions.

## Background operation (Android / One UI)
- NotificationListenerService is bound by the system while access is granted; rebinding after reboot/update/process
  death is done by the system (`requestRebind` on disconnect). On connect, active notifications are re-scanned (idempotent).
- No foreground service, no boot receiver of our own. WorkManager (which reschedules itself after boot) runs:
  budget checks, daily maintenance (recurring detection, diagnostics pruning, notification-access health check),
  automatic backups, optional AI audits (Wi-Fi, battery not low).
- Limitation: notifications posted while the listener is unbound and already dismissed cannot be recovered.

## AI design
- `AiGateway` is the only path to a model: checks enabled/consent/paid-tier flags, prefers on-device Gemini Nano,
  caches by request hash, enforces daily request limit and monthly USD budget (auto-pause), records token usage/cost.
- Only `AiTransaction` (date, amount, currency, sanitized merchant, category, type, status, anonymous ref) is sent.
- Responses are validated against strict schemas: unknown refs, invented categories, out-of-range confidence and
  forbidden fields (amount, date, delete, merge) are dropped and counted.
- Accepting a finding calls the normal validated service (e.g. `merge` re-checks amount/currency/direction) and writes
  `AI_ACCEPTED`/`AI_REJECTED` to the audit log.
- Assistant: the model may only choose from 9 deterministic SQL-backed tools and word their results; numbers in the
  answer must appear in tool output (`NumberGrounding`) or the verified deterministic text is shown instead.
- API key: entered by the user, stored encrypted with Android Keystore; optional user proxy URL. No key in source/APK.
- ML Kit GenAI Prompt API is pinned to 1.0.0-beta2 (later versions require Kotlin ≥2.3 metadata); the app module
  compiles with `-Xskip-metadata-version-check` for that artifact only.

## Security
Keystore AES-GCM for secrets; PBKDF2-SHA256 (210k iterations) + AES-256-GCM for portable backups with header bound as AAD
and SHA-256 integrity check; `allowBackup=false` + data-extraction rules exclude everything; CSV export guards formula injection;
search uses bound SQL parameters only.

## Permissions
Declared: POST_NOTIFICATIONS, USE_BIOMETRIC, INTERNET (cloud AI only). Merged from libraries: WAKE_LOCK, RECEIVE_BOOT_COMPLETED,
FOREGROUND_SERVICE, ACCESS_NETWORK_STATE (WorkManager), USE_FINGERPRINT (biometric), AICore bind (ML Kit).
Not requested: QUERY_ALL_PACKAGES (uses `<queries>` for launcher apps), accessibility, SMS read permissions.
