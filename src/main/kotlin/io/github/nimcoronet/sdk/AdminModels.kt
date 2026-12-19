package io.github.nimcoronet.sdk

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Response of `POST /api/settings/apple/generate-client-secret`. */
@Serializable
public data class AppleClientSecret(
    public val secret: String = "",
)

/** One bucket of `GET /api/logs/stats`. */
@Serializable
public data class HourlyStats(
    public val total: Int = 0,
    public val date: String = "",
)

/** Column metadata returned by the SQL API. */
public data class SqlColumn(
    public val name: String = "",
    public val type: String = "",
    public val nullable: Boolean = false,
)

/** Response of `POST /api/sql`. */
public data class SqlResult(
    public val execTime: Int = 0,
    public val affectedRows: Int = 0,
    public val columns: List<SqlColumn> = emptyList(),
    public val rows: List<List<String?>> = emptyList(),
) {
    public companion object {
        public fun fromJson(obj: JsonObject): SqlResult {
            val execTime = (obj["execTime"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
            val affectedRows = (obj["affectedRows"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
            val columns = (obj["columns"] as? JsonArray)?.mapNotNull { element ->
                val column = element as? JsonObject ?: return@mapNotNull null
                SqlColumn(
                    name = (column["name"] as? JsonPrimitive)?.content ?: "",
                    type = (column["type"] as? JsonPrimitive)?.content ?: "",
                    nullable = (column["nullable"] as? JsonPrimitive)?.content == "true",
                )
            } ?: emptyList()
            val rows = (obj["rows"] as? JsonArray)?.mapNotNull { rowElement ->
                val row = rowElement as? JsonArray ?: return@mapNotNull null
                row.map { cell ->
                    when (cell) {
                        is JsonNull -> null
                        is JsonPrimitive -> cell.content
                        else -> cell.toString()
                    }
                }
            } ?: emptyList()
            return SqlResult(
                execTime = execTime,
                affectedRows = affectedRows,
                columns = columns,
                rows = rows,
            )
        }
    }
}
