package com.smrt.technician.data

import com.smrt.technician.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Talks to the same Neon Postgres database the Flask app uses, through Neon's
 * serverless "SQL over HTTP" endpoint (https://<host>/sql). No Postgres driver
 * is needed, which keeps the Android app small and reliable.
 */
object NeonSql {

    private val endpoint = "https://${BuildConfig.NEON_HOST}/sql"

    private val connectionString: String
        get() {
            fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
            return "postgresql://${enc(BuildConfig.NEON_USER)}:${enc(BuildConfig.NEON_PASSWORD)}" +
                "@${BuildConfig.NEON_HOST}/${BuildConfig.NEON_DB}?sslmode=require"
        }

    /** Runs one statement and returns the rows as JSON objects. Call off the main thread. */
    fun query(sql: String, params: List<Any?> = emptyList()): List<JSONObject> {
        var lastError: IOException? = null
        repeat(2) { attempt ->
            try {
                return execute(sql, params)
            } catch (e: DbRejectedException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                // A sleeping Neon compute can fail the very first request: retry once.
                if (attempt == 0) Thread.sleep(800)
            }
        }
        throw lastError ?: IOException("Database request failed")
    }

    private fun execute(sql: String, params: List<Any?>): List<JSONObject> {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Neon-Connection-String", connectionString)
        }
        try {
            val body = JSONObject().apply {
                put("query", sql)
                put("params", JSONArray().also { arr ->
                    params.forEach { arr.put(it ?: JSONObject.NULL) }
                })
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("message") }.getOrNull()
                if (code in 400..499) throw DbRejectedException(msg?.ifBlank { null } ?: "Database error ($code)")
                throw IOException(msg?.ifBlank { null } ?: "Database error ($code)")
            }
            val rows = JSONObject(text).optJSONArray("rows") ?: JSONArray()
            return List(rows.length()) { rows.getJSONObject(it) }
        } finally {
            conn.disconnect()
        }
    }
}

/** The server understood the request and refused it (bad SQL, auth...). Not worth retrying. */
class DbRejectedException(message: String) : IOException(message)
