# Batch

Batch requests are queued with `pb.createBatch()` and sent transactionally to `POST /api/batch`.

## Building and sending a batch

```kotlin
val batch = pb.createBatch()
batch.collection("posts").create(mapOf("title" to "First"))
batch.collection("posts").update("RECORD_ID", mapOf("title" to "Updated"))
batch.collection("posts").upsert(mapOf("id" to "RECORD_ID", "title" to "Upserted"))
batch.collection("posts").delete("OTHER_RECORD_ID")

val results: List<BatchResult> = batch.send()
results.forEach { result ->
    println("${result.status}: ${result.body}")
}
```

`pb.createBatch()` returns a `BatchService`. `batch.collection(nameOrId)` returns a `SubBatchService` (cached per
collection on the batch) with four request builders:

| Method | HTTP request |
| --- | --- |
| `create(body = emptyMap(), files = emptyList(), options = RecordOptions())` | `POST /api/collections/{collection}/records` |
| `update(id, body = emptyMap(), files = emptyList(), options = RecordOptions())` | `PATCH /api/collections/{collection}/records/{id}` |
| `upsert(body = emptyMap(), files = emptyList(), options = RecordOptions())` | `PUT /api/collections/{collection}/records` |
| `delete(id, options = RecordOptions())` | `DELETE /api/collections/{collection}/records/{id}` |

Sub-request `options` support `expand`, `fields`, `query` (serialized into the sub-request URL) and `headers` (sent
as the sub-request's headers; these are separate from the outer batch request headers).

`send(options = SendOptions())` posts the queued requests and returns the response array parsed into
`List<BatchResult>`, in request order. Each `BatchResult` has:

- `status: Int` — the sub-request HTTP status code.
- `body: JsonElement` — the parsed sub-request response body (`JsonNull` when absent).

## Batch payload format

The request body is JSON of the form:

```json
{
  "requests": [
    {
      "method": "POST",
      "url": "/api/collections/posts/records",
      "headers": {},
      "body": { "title": "First" }
    }
  ]
}
```

## File uploads in a batch

When a batched request includes files, the SDK sends the batch as `multipart/form-data`: the request metadata is in
an `@jsonPayload` JSON part and each file is a part named `requests.N.field`, matching the official SDKs.

Files can be supplied either through the `files` parameter or directly in the body:

```kotlin
val batch = pb.createBatch()
batch.collection("posts").create(
    body = mapOf(
        "title" to "With photo",
        // A FileUpload in the body is extracted into the batch files automatically
        "photo" to FileUpload("photo", "photo.jpg", jpegBytes, "image/jpeg"),
    ),
)
batch.collection("posts").update(
    "RECORD_ID",
    body = mapOf("title" to "Updated photo"),
    files = listOf(FileUpload("photo", "new.jpg", newJpegBytes, "image/jpeg")),
)
val results = batch.send()
```

A body value that is a `FileUpload` (or a non-empty list consisting only of `FileUpload`s) is moved out of the JSON
body and uploaded as a file part for that field.
