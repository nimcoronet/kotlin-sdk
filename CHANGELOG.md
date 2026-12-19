# Changelog

All notable changes to the Coronet Kotlin SDK are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0] - 2026-12-19

Initial release.

### Added

- `Coronet` client (with `PocketBase` typealias) targeting Kotlin/JVM 11 / Android-compatible bytecode.
  - Configurable base URL with subdomain and path prefix (`/t/<slug>`) support.
  - `buildUrl`, `filter` (JS-compatible escaping), raw `send`, and `beforeSend` / `afterSend` hooks.
  - `ClientException` error mapping with `status`, `response`, `data`, `isAbort`, and `originalError`.
- Auth stores:
  - `AuthStore` / `MemoryAuthStore` with token, record, JWT expiry check, superuser check, change listeners.
  - `AsyncAuthStore` with ordered async persistence for SharedPreferences/DataStore.
- Records and auth (`pb.collection(name)`):
  - Paginated `getList`, `getFullList`, `getFirstListItem`, `getOne`, `create`, `update`, `delete`.
  - File uploads via `FileUpload` with multipart and `@jsonPayload` handling.
  - `listAuthMethods`, password auth, OAuth2 code auth, OTP, auth refresh, password reset, verification,
    email change, and superuser impersonation.
  - Coronet extensions `authAnonymous()` and `upgradeAnonymous()`.
- Realtime (`pb.realtime`, `collection.subscribe`):
  - SSE subscriptions with `PB_CONNECT` client id handling and subscription state submission.
  - Automatic reconnect with backoff, resubscription, and re-submission on auth change.
  - `unsubscribe`, `unsubscribeByPrefix`, `isConnected`, and `onDisconnect`.
- Files (`pb.files`):
  - `getURL` for record file URLs with thumb/download/token options.
  - `getToken` for private file access tokens.
- Batch (`pb.createBatch()`):
  - Transactional create/update/upsert/delete requests with multipart file support.
- Admin services (superuser):
  - Collections: `getList`, `getFullList`, `getOne`, `create`, `update`, `delete`, `truncate`, `import`,
    `getScaffolds`.
  - Settings: `getAll`, `update`, `testS3`, `testEmail`, `generateAppleClientSecret`.
  - Logs: `getList`, `getOne`, `getStats`.
  - Backups: `getFullList`, `create`, `upload`, `delete`, `restore`, `getDownloadURL`.
  - Crons: `getFullList`, `run`.
  - Health: `check`.
  - SQL: `run` (`POST /api/sql`).
- Models and DTOs: `RecordModel`, `ResultList`, `CollectionModel`, `RecordAuthResponse`, `AuthMethodsList`,
  `LogModel`, `BackupFileInfo`, `CronJob`, `HealthCheck`, `HourlyStats`, `AppleClientSecret`, `SqlResult`,
  `SqlColumn`.
- Unit tests with MockWebServer for client core, filters, auth store, multipart, records/auth, realtime, files,
  batch, and admin services.
- Opt-in integration tests and `scripts/integration.sh` for Coronet and reference PocketBase servers.
- Maven publication (`com.github.nimcoronet:kotlin-sdk`) with sources and javadoc jars, JitPack configuration,
  README, and GitHub Actions CI.
