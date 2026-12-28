package dev.daily.shared

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// The API without a session, for what everyone may see.
object PublicApi {
    const val URL = "https://api.daily.dev/"
    private const val TIMEOUT_MS = 8_000

    suspend fun request(
        query: String,
        variables: JSONObject = JSONObject(),
        url: String = URL,
    ): JSONObject {
        val answer = post(url, query, variables)
        return answer.optJSONObject("data")?.takeIf { !answer.has("errors") }
            ?: throw IOException("The API did not answer the question")
    }

    // The whole answer, errors included.
    suspend fun post(
        url: String,
        query: String,
        variables: JSONObject,
        headers: Map<String, String> = emptyMap(),
    ): JSONObject = runInterruptible(Dispatchers.IO) {
        val body = JSONObject().put("query", query).put("variables", variables).toString().toByteArray()
        val connection = URL(url + "graphql").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            headers.forEach(connection::setRequestProperty)
            // Without a length up front the system may quietly send it again on
            // a lost connection, and post a comment twice.
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            // GraphQL says what is wrong in the body, whatever the status.
            val stream = if (connection.responseCode < 400) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
                ?: throw IOException("HTTP ${connection.responseCode}")
            JSONObject(text)
        } catch (error: JSONException) {
            throw IOException("HTTP ${connection.responseCode}", error)
        } finally {
            connection.disconnect()
        }
    }
}
