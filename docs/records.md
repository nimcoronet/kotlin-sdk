# Records

`pb.collection(nameOrId)` returns a cached `RecordService` for a collection. It handles CRUD and auth endpoints for
that collection.

```kotlin
val posts = pb.collection("posts")
```

## List options and record options

`ListOptions` extends `RecordOptions`. Both are plain classes with named constructor arguments and defaults:

```kotlin
ListOptions(
    filter = "...",
    sort = "-created",
    expand = "author",
    fields = "id,title,created,expand.author.name",
    skipTotal = false,
    query = mapOf("custom" to "value"), // extra query parameters
    headers = mapOf("X-Trace" to "1"),
    batch = 1000,                       // page size used by getFullList
)

RecordOptions(
    expand = "author",
    fields = "id,title",
    query = mapOf("custom" to "value"),
    headers = mapOf("X-Trace" to "1"),
)
```

| Option | Type | Description |
| --- | --- | --- |
| `filter` | `String?` | Filter expression (only on `ListOptions`) |
| `sort` | `String?` | Sort expression (only on `ListOptions`) |
| `skipTotal` | `Boolean?` | Sent as `skipTotal=1`/`skipTotal=0` (only on `ListOptions`) |
| `batch` | `Int` | Page size used by `getFullList`, default `1000` (only on `ListOptions`) |
| `expand` | `String?` | Comma-separated relations to expand |
| `fields` | `String?` | Comma-separated field mask |
| `query` | `Map<String, Any?>` | Extra query parameters |
| `headers` | `Map<String, String>` | Extra per-request headers |

## Listing

```kotlin
// Paginated list
val page: ResultList<RecordModel> = posts.getList(
    page = 1,
    perPage = 30,
    options = ListOptions(
        filter = pb.filter("published = true && title ~ {:q}", mapOf("q" to "kotlin")),
        sort = "-created",
        expand = "author",
    ),
)
println("${page.page}/${page.totalPages} (${page.totalItems} items)")
page.items.forEach { record ->
    println("${record.id}: ${record.getString("title")}")
}

// Fetch all pages (batch defaults to 1000)
val all: List<RecordModel> = posts.getFullList(batch = 500, options = ListOptions(sort = "title"))
// Or pass batch inside ListOptions:
val all2 = posts.getFullList(ListOptions(sort = "title", batch = 500))

// First matching record (throws a 404 ClientException when none match)
val first: RecordModel = posts.getFirstListItem(
    pb.filter("slug = {:slug}", mapOf("slug" to "hello")),
)
```

`getFullList` requests pages with `skipTotal=1` until a page has fewer items than the batch size.
`getFirstListItem(filter, options)` requests `page=1&perPage=1` and raises a synthetic 404 `ClientException`
(`status = 404`, message `"The requested resource wasn't found."`) when the list is empty.

`ResultList<T>` has `page`, `perPage`, `totalItems`, `totalPages` and `items`.

## Single record, create, update, delete

```kotlin
val one: RecordModel = posts.getOne("RECORD_ID", RecordOptions(expand = "author", fields = "id,title"))

val created: RecordModel = posts.create(
    body = mapOf("title" to "Hello", "count" to 1, "published" to true),
    options = RecordOptions(expand = "author"),
)

val updated: RecordModel = posts.update(
    "RECORD_ID",
    mapOf("title" to "Updated"),
    options = RecordOptions(fields = "id,title"),
)

val deleted: Boolean = posts.delete("RECORD_ID")
```

Signatures:

- `getList(page = 1, perPage = 30, options = ListOptions())`
- `getFullList(batch = 1000, options = ListOptions())` and `getFullList(options: ListOptions)`
- `getFirstListItem(filter: String, options = ListOptions())`
- `getOne(id: String, options = RecordOptions())`
- `create(body = emptyMap(), files = emptyList(), options = RecordOptions())`
- `update(id, body = emptyMap(), files = emptyList(), options = RecordOptions())`
- `delete(id, options = RecordOptions()): Boolean`

All of them are `suspend` functions. `getOne` throws a synthetic 404 `ClientException` when the id is empty.
`update` merges the returned fields into `authStore.record` when the updated record is the currently signed-in
record, and `delete` clears the auth store when the deleted record is the signed-in one.

## RecordModel

`RecordModel` wraps the raw `JsonObject` in `data` and offers typed accessors:

```kotlin
val record: RecordModel = posts.getOne("RECORD_ID")

record.id
record.collectionId
record.collectionName
record.expand                    // JsonObject?

record.getString("title")
record.getInt("count")
record.getLong("views")
record.getDouble("rating")
record.getBoolean("published")
record.getStringList("tags")
record.get<MyField>("metadata")  // decoded with kotlinx.serialization
record.jsonValue("expand.author.name") // nested lookup, JsonElement?

record.toJson()                  // JsonObject
record.copyWith("published", JsonPrimitive(true))
val typed: MyRecord = record.decode()
```

Every getter accepts a default value (`getString(field, defaultValue)`, etc.). Dotted field paths such as
`expand.author.name` are resolved through nested objects and arrays. `get<T>(field)` returns `null` (or the supplied
default) when the field is missing or cannot be decoded.

## Typed decode with kotlinx.serialization

Define a `@Serializable` class matching the record fields and decode the whole record:

```kotlin
import kotlinx.serialization.Serializable
import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.RecordModel
import io.github.nimcoronet.sdk.defaultJson

@Serializable
data class Post(
    val id: String = "",
    val title: String = "",
    val published: Boolean = false,
)

val record: RecordModel = pb.collection("posts").getOne("RECORD_ID")
val post: Post = record.decode()          // uses defaultJson by default
val postWithCustomJson: Post = record.decode(customJson)
```

`decode` uses `defaultJson` (lenient, ignores unknown keys) unless you pass your own `Json`. `CollectionModel`
provides the same `decode(json)` helper for collections.

Coronet can generate matching Kotlin data classes from your collections and migrations; see the
[Coronet type generation guide](https://nimcoronet.github.io/coronet/wiki/library/typegen/).

## File uploads on records

`create` and `update` accept `files = listOf(FileUpload(...))`. See [Files](files.md) for `FileUpload` and
multipart details.
