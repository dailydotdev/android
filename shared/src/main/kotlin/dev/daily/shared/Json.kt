package dev.daily.shared

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

// `optString` answers "null" for a JSON null.
fun JSONObject.text(name: String): String? =
    if (isNull(name)) null else optString(name).trim().takeIf(String::isNotEmpty)

fun JSONObject.int(name: String): Int? = if (isNull(name)) null else optInt(name)

fun JSONObject.date(name: String): Instant? = text(name)?.let(::parseDate)

fun JSONArray?.objects(): List<JSONObject> =
    (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }

fun JSONArray?.strings(): List<String> = (0 until (this?.length() ?: 0)).map { this!!.optString(it) }

// The nodes of a GraphQL connection.
fun JSONObject.nodes(name: String): List<JSONObject> =
    optJSONObject(name)?.optJSONArray("edges").objects().mapNotNull { it.optJSONObject("node") }

fun parseDate(value: String): Instant? = try {
    OffsetDateTime.parse(value).toInstant()
} catch (_: DateTimeParseException) {
    null
}
