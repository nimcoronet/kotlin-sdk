# Testing

## Unit tests

Unit tests use OkHttp `MockWebServer` and run without a server. They cover the client core, filter escaping, auth
store, multipart encoding, records/auth, realtime protocol, files, batch and admin services.

```bash
./gradlew test
```

The unit test suite verifies methods, paths, query encoding, headers (`Authorization`, `Accept-Language`),
request bodies and multipart payloads, error mapping, auth store updates and realtime protocol handling with a
scripted SSE stream.

Build and publish locally for JitPack-style verification:

```bash
./gradlew build publishToMavenLocal
```

## Integration tests

Integration tests are tagged `integration` and skipped unless `CORONET_URL` / `POCKETBASE_URL` are set. They
exercise the real flows (records, auth, files, realtime, batch and admin services) against a running Coronet and/or
reference PocketBase server.

The `scripts/integration.sh` helper starts fresh Coronet (with `--anonymousAuth=users`) and reference PocketBase
instances on free ports in `8600-8649`, creates superusers through each CLI, runs the integration tests against
both, and stops both servers:

```bash
CORONET_BIN=../nimbase/tmp/coronet-dev \
PB_BIN=../nimbase/tmp/pocketbase-ref \
./scripts/integration.sh
```

Environment overrides used by the script:

| Variable | Default | Description |
| --- | --- | --- |
| `CORONET_BIN` | `../nimbase/tmp/coronet-dev` | Coronet server binary |
| `PB_BIN` | `../nimbase/tmp/pocketbase-ref` | Reference PocketBase binary |
| `JAVA_HOME` | auto-detected under `../nimbase/tmp/tools/jdk-*` | JDK used by Gradle |
| `CORONET_ADMIN_EMAIL` | `admin@example.com` | Superuser email created in both servers |
| `CORONET_ADMIN_PASSWORD` | `1234567890` | Superuser password created in both servers |

To run the integration tests directly against already-running servers, set `CORONET_URL` and/or `POCKETBASE_URL`
and run:

```bash
./gradlew test --tests '*IntegrationTest*'
```

Anonymous-auth tests run only against Coronet, since the anonymous endpoints are a Coronet extension.
