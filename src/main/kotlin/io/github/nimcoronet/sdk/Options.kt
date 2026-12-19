package io.github.nimcoronet.sdk

/** Shared options for requests against a service. */
public open class RecordOptions @JvmOverloads constructor(
    public open val expand: String? = null,
    public open val fields: String? = null,
    public open val query: Map<String, Any?> = emptyMap(),
    public open val headers: Map<String, String> = emptyMap(),
)

/** Options for list endpoints (extends [RecordOptions]). */
public class ListOptions @JvmOverloads constructor(
    expand: String? = null,
    fields: String? = null,
    query: Map<String, Any?> = emptyMap(),
    headers: Map<String, String> = emptyMap(),
    public val filter: String? = null,
    public val sort: String? = null,
    public val skipTotal: Boolean? = null,
    public val batch: Int = 1000,
) : RecordOptions(expand, fields, query, headers)

/** Options for the raw [Coronet.send] escape hatch. */
public data class SendOptions @JvmOverloads constructor(
    public val method: String = "GET",
    public val body: Any? = null,
    public val query: Map<String, Any?> = emptyMap(),
    public val headers: Map<String, String> = emptyMap(),
    public val files: List<FileUpload> = emptyList(),
)

/** Result returned by [Coronet.beforeSend] to rewrite the request. */
public data class BeforeSendResult @JvmOverloads constructor(
    public val url: String? = null,
    public val options: SendOptions? = null,
)
