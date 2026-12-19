package io.github.nimcoronet.sdk

import kotlinx.serialization.json.JsonObject

/**
 * Normalized client error, mirroring the JS SDK's `ClientResponseError`.
 *
 * @property url the request url (or locally built url for synthetic errors)
 * @property status the HTTP status code, 0 for transport errors
 * @property response the parsed JSON error response (if any)
 * @property isAbort true when the request was cancelled/aborted
 * @property originalError the underlying exception, if any
 */
public class ClientException @JvmOverloads constructor(
    public val url: String = "",
    public val status: Int = 0,
    public val response: JsonObject = JsonObject(emptyMap()),
    public val isAbort: Boolean = false,
    public val originalError: Throwable? = null,
) : Exception(buildMessage(response, status, isAbort, originalError)) {

    /** Field-level validation errors (`response.data`). */
    public val data: JsonObject
        get() = response["data"] as? JsonObject ?: JsonObject(emptyMap())

    internal companion object {
        private fun buildMessage(
            response: JsonObject,
            status: Int,
            isAbort: Boolean,
            originalError: Throwable?,
        ): String {
            val responseMessage = (response["message"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            if (!responseMessage.isNullOrEmpty()) return responseMessage
            if (isAbort) return "The request was aborted."
            val originalMessage = originalError?.message
            if (!originalMessage.isNullOrEmpty()) return originalMessage
            return if (status >= 400) "Something went wrong." else "Something went wrong."
        }
    }
}
