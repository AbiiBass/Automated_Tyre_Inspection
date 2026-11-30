package com.smrt.technician.data

import com.smrt.technician.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Tiny S3 client (PUT / GET / DELETE object) for the private "assets" bucket on
 * Neon Object Storage. Path-style addressing + AWS Signature V4, exactly what
 * boto3 is configured for in db.py.
 */
object S3Client {

    private val endpoint = BuildConfig.S3_ENDPOINT.trimEnd('/')
    private val host: String = URL(endpoint).host.let { h ->
        val port = URL(endpoint).port
        if (port == -1 || port == 443) h else "$h:$port"
    }
    private val bucket = BuildConfig.S3_BUCKET
    private val region = BuildConfig.S3_REGION

    fun put(key: String, body: ByteArray, contentType: String) {
        val conn = open("PUT", key, body, contentType)
        try {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            check(conn, "upload photo")
        } finally {
            conn.disconnect()
        }
    }

    fun get(key: String): ByteArray {
        val conn = open("GET", key, ByteArray(0), null)
        try {
            check(conn, "load photo")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    fun delete(key: String) {
        if (key.isBlank()) return
        val conn = open("DELETE", key, ByteArray(0), null)
        try {
            val code = conn.responseCode
            if (code !in 200..299 && code != 404) check(conn, "delete photo")
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------- internals

    private fun check(conn: HttpURLConnection, what: String) {
        val code = conn.responseCode
        if (code !in 200..299) {
            val detail = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(200)
            throw IOException("Could not $what (HTTP $code) $detail".trim())
        }
    }

    private fun encodePath(key: String): String =
        "/" + bucket + "/" + key.split("/").joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
        }

    private fun open(method: String, key: String, body: ByteArray, contentType: String?): HttpURLConnection {
        val path = encodePath(key)
        val now = Date()
        val amzDate = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(now)
        val dateStamp = amzDate.substring(0, 8)
        val payloadHash = sha256Hex(body)

        val signedHeaders = "host;x-amz-content-sha256;x-amz-date"
        val canonicalHeaders =
            "host:$host\nx-amz-content-sha256:$payloadHash\nx-amz-date:$amzDate\n"
        val canonicalRequest = listOf(method, path, "", canonicalHeaders, signedHeaders, payloadHash)
            .joinToString("\n")

        val scope = "$dateStamp/$region/s3/aws4_request"
        val stringToSign = "AWS4-HMAC-SHA256\n$amzDate\n$scope\n" + sha256Hex(canonicalRequest.toByteArray())

        var k = hmac("AWS4${BuildConfig.S3_SECRET_KEY}".toByteArray(), dateStamp)
        k = hmac(k, region)
        k = hmac(k, "s3")
        k = hmac(k, "aws4_request")
        val signature = hmac(k, stringToSign).joinToString("") { "%02x".format(it) }

        val authorization = "AWS4-HMAC-SHA256 Credential=${BuildConfig.S3_ACCESS_KEY}/$scope, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"

        return (URL("$endpoint$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("x-amz-date", amzDate)
            setRequestProperty("x-amz-content-sha256", payloadHash)
            setRequestProperty("Authorization", authorization)
            if (contentType != null) setRequestProperty("Content-Type", contentType)
        }
    }

    private fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun hmac(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }
}
