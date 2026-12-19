# Files

File URLs, file tokens and uploads are handled by `pb.files` and `FileUpload`.

## Building file URLs

`pb.files.getURL(record, filename, thumb = null, download = null, token = null)` builds an absolute URL for a
record file:

```kotlin
val record = pb.collection("posts").getOne("RECORD_ID")
val filename = record.getString("attachment")

val url = pb.files.getURL(record, filename)
val thumbUrl = pb.files.getURL(record, filename, thumb = "100x100")
val downloadUrl = pb.files.getURL(record, filename, download = true)
val tokenizedUrl = pb.files.getURL(record, filename, token = privateToken)
```

The URL uses `record.collectionId` (falling back to `record.collectionName`) and `record.id`:

```
{baseUrl}/api/files/{collection}/{recordId}/{filename}
```

Optional query parameters are `thumb`, `download=true` (only when `download` is `true`) and `token`. The method
returns an empty string when the filename, record id, or collection reference is missing. `getUrl` is a legacy
alias for `getURL`.

## Private file tokens

```kotlin
val privateToken: String = pb.files.getToken()
```

`getToken(options = SendOptions())` sends `POST /api/files/token` with the current auth state and returns the
short-lived file access token string (or an empty string when the response has no token). Pass it to `getURL` via
the `token` parameter, or use it as the superuser token for backup downloads.

## Uploading files

Uploads happen through record `create` and `update` by passing `FileUpload` objects in the `files` list:

```kotlin
val fileRecord = pb.collection("posts").create(
    body = mapOf("title" to "Photo"),
    files = listOf(FileUpload("photo", "photo.jpg", jpegBytes, "image/jpeg")),
)
```

`FileUpload` has three constructors:

```kotlin
// From bytes
FileUpload(field, filename, bytes, contentType = "application/octet-stream")

// From a File (filename defaults to file.name)
FileUpload(field, file, filename = file.name, contentType = "application/octet-stream")

// From an InputStream
FileUpload(field, filename, stream, contentType = "application/octet-stream")
```

- `field` is the record field name.
- `filename` is the uploaded file name.
- `contentType` is the MIME content type (default `application/octet-stream`).

When a request includes files, the SDK sends `multipart/form-data`:

- String, character, boolean and number body fields are sent as plain form parts.
- Non-primitive values (`null`, maps, lists, nested objects, JSON objects/arrays) are collected into a single
  `@jsonPayload` JSON part, matching the official JS SDK behaviour.
- Each `FileUpload` is sent as a file part named after its `field`.

```kotlin
val updated = pb.collection("posts").update(
    "RECORD_ID",
    body = mapOf(
        "title" to "With attachment",
        "tags" to listOf("a", "b"), // sent in @jsonPayload
        "published" to true,        // sent as a plain form field
    ),
    files = listOf(FileUpload("attachment", "notes.txt", "hello".toByteArray(), "text/plain")),
)
```

The same multipart encoding is used for raw `pb.send(..., SendOptions(files = ...))`, batch file uploads, and
backup uploads.
