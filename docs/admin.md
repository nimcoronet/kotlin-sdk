# Admin services

Admin endpoints require a superuser token. The SDK methods send the current `pb.authStore.token` as
`Authorization`; the server validates it.

```kotlin
val superuser = pb.collection("_superusers").authWithPassword("admin@example.com", "1234567890")
```

All admin methods are `suspend` functions and accept a trailing `options: RecordOptions = RecordOptions()` (or
`ListOptions` for list endpoints) for `expand`, `fields`, `query` and `headers`, unless noted otherwise.

## Collections (`pb.collections`)

```kotlin
val collectionsPage = pb.collections.getList(1, 30, ListOptions(sort = "name"))
val collections = pb.collections.getFullList(batch = 100, options = ListOptions(filter = "type = 'base'"))
val usersCollection = pb.collections.getOne("users")
val scaffolds = pb.collections.getScaffolds() // Map<String, CollectionModel>: base, auth, view

val created = pb.collections.create(
    mapOf(
        "name" to "notes",
        "type" to "base",
        "listRule" to "",
        "viewRule" to "",
        "createRule" to "",
        "updateRule" to "",
        "deleteRule" to "",
        "fields" to listOf(
            mapOf("name" to "title", "type" to "text", "required" to true),
            mapOf("name" to "done", "type" to "bool"),
        ),
    ),
)
val updated = pb.collections.update(created.id, mapOf("listRule" to null))
val truncated: Boolean = pb.collections.truncate("notes") // delete all records in the collection
val deleted: Boolean = pb.collections.delete(created.id)

// Import a collections configuration (maps, JsonObjects or CollectionModel instances)
pb.collections.`import`(
    collections = listOf(
        mapOf("name" to "tags", "type" to "base"),
    ),
    deleteMissing = false,
)

// Extract a collection rule value
println(created.name)
println(created.type)
println(created.system)
println(created.listRule)
println(created.fields)
println(created.indexes)
```

Methods:

- `getList(page = 1, perPage = 30, options = ListOptions()): ResultList<CollectionModel>`
- `getFullList(batch = 1000, options = ListOptions())` and `getFullList(options: ListOptions)`
- `getOne(id, options = RecordOptions()): CollectionModel`
- `create(body = emptyMap(), options = RecordOptions()): CollectionModel`
- `update(id, body = emptyMap(), options = RecordOptions()): CollectionModel`
- `delete(id, options = RecordOptions()): Boolean`
- `truncate(collectionIdOrName, options = RecordOptions()): Boolean`
- `` `import`(collections: List<Any?>, deleteMissing: Boolean = false, options = RecordOptions()): Boolean ``
- `getScaffolds(options = RecordOptions()): Map<String, CollectionModel>`

`CollectionModel` exposes `id`, `name`, `type`, `system`, `listRule`, `viewRule`, `createRule`, `updateRule`,
`deleteRule`, `fields`, `indexes`, `getString`, `getBoolean`, `decode`, `toJson` and `toString`.

## Settings (`pb.settings`)

```kotlin
val settings = pb.settings.getAll()
val updated = pb.settings.update(mapOf("meta" to mapOf("appName" to "My App")))

// S3 filesystem test: filesystem is "storage" (default) or "backups"
pb.settings.testS3("storage")

// Test email: collection, recipient, template ("verification", "password-reset", "email-change", "otp", "login-alert")
pb.settings.testEmail("users", "test@example.com", "verification")

val secret = pb.settings.generateAppleClientSecret(
    clientId = "com.example.web",
    teamId = "1234567890",
    keyId = "1234567891",
    privateKey = "-----BEGIN PRIVATE KEY-----\n...\n-----END PRIVATE KEY-----",
    duration = 3600,
)
println(secret.secret)
```

- `getAll(options = RecordOptions()): JsonObject`
- `update(body = emptyMap(), options = RecordOptions()): JsonObject`
- `testS3(filesystem = "storage", options = RecordOptions()): Boolean`
- `testEmail(collectionIdOrName, toEmail, emailTemplate, options = RecordOptions()): Boolean`
- `generateAppleClientSecret(clientId, teamId, keyId, privateKey, duration, options = RecordOptions()): AppleClientSecret`

## Logs (`pb.logs`)

```kotlin
val logs = pb.logs.getList(
    page = 1,
    perPage = 30,
    options = ListOptions(filter = "data.status>=400", sort = "-created", fields = "id,created,level,message"),
)
logs.items.forEach { log ->
    println("${log.created} [${log.level}] ${log.message}")
}

val log = pb.logs.getOne("LOG_ID")
val stats = pb.logs.getStats()                          // List<HourlyStats>
val errorStats = pb.logs.getStats(filter = "level>=8")  // optional filter overload
```

- `getList(page = 1, perPage = 30, options = ListOptions()): ResultList<LogModel>`
- `getOne(id, options = RecordOptions()): LogModel` (throws a synthetic 404 `ClientException` for an empty id)
- `getStats(options = RecordOptions()): List<HourlyStats>`
- `getStats(filter: String, options = RecordOptions()): List<HourlyStats>`

`LogModel` fields are `id`, `created`, `updated`, `level`, `message` and `data: JsonObject`. `HourlyStats` has
`total` and `date`.

## Backups (`pb.backups`)

```kotlin
val backups = pb.backups.getFullList()
val created: Boolean = pb.backups.create("my_backup.zip")

// Upload an existing backup (multipart field must be "file", MIME type application/zip)
val uploaded = pb.backups.upload(
    FileUpload("file", "existing_backup.zip", zipBytes, "application/zip"),
)

// Download URL using a superuser file token (pb.files.getToken())
val downloadUrl = pb.backups.getDownloadURL(token = pb.files.getToken(), key = "my_backup.zip")

// Restore (server restarts/restores asynchronously) and delete
val restored: Boolean = pb.backups.restore("my_backup.zip")
val deleted: Boolean = pb.backups.delete("my_backup.zip")
```

- `getFullList(options = RecordOptions()): List<BackupFileInfo>`
- `create(basename, options = RecordOptions()): Boolean`
- `upload(body = emptyMap(), files = emptyList(), options = RecordOptions()): Boolean`
- `upload(file: FileUpload, options = RecordOptions()): Boolean`
- `delete(key, options = RecordOptions()): Boolean`
- `restore(key, options = RecordOptions()): Boolean`
- `getDownloadURL(token, key, query = emptyMap()): String`

`BackupFileInfo` fields are `key`, `size` and `modified`.

## Crons (`pb.crons`)

```kotlin
val jobs = pb.crons.getFullList()
jobs.forEach { println("${it.id}: ${it.expression}") }
val ran: Boolean = pb.crons.run("__pbLogsCleanup__")
```

- `getFullList(options = RecordOptions()): List<CronJob>`
- `run(jobId, options = RecordOptions()): Boolean`

`CronJob` fields are `id` and `expression`.

## Health (`pb.health`)

```kotlin
val health = pb.health.check()
println("${health.code} ${health.message} ${health.data}")
```

`check(options = RecordOptions()): HealthCheck`. `HealthCheck` fields are `code`, `message` and `data: JsonObject`.

## SQL (`pb.sql`)

Superuser-only raw SQL execution against `POST /api/sql`:

```kotlin
val result = pb.sql.run("SELECT id, title FROM posts LIMIT 5")
println(result.execTime)
println(result.affectedRows)
result.columns.forEach { println("${it.name}:${it.type} nullable=${it.nullable}") }
result.rows.forEach { row -> println(row.joinToString(" | ")) }

val write = pb.sql.run("UPDATE posts SET published = 1")
println("Updated ${write.affectedRows} rows")
```

`run(query, options = RecordOptions()): SqlResult`. `SqlResult` has `execTime` (milliseconds as reported by the
server), `affectedRows`, `columns: List<SqlColumn>` and `rows: List<List<String?>>`. `SqlColumn` has `name`, `type`
and `nullable`.
