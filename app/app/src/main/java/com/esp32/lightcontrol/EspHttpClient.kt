package com.esp32.lightcontrol

import android.net.Network
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal HTTP client that binds each request strictly to the ESP32 Wi-Fi [Network]
 * via [Network.openConnection] so mobile data / cellular internet stays completely untouched
 * for all other apps and connections.
 */
object EspHttpClient {

    private const val DEFAULT_CONNECT_TIMEOUT_MS = 2200
    private const val DEFAULT_READ_TIMEOUT_MS = 2200

    sealed class HttpResult {
        data class Success(val body: String) : HttpResult()
        data class Failure(val message: String, val httpCode: Int? = null) : HttpResult()
    }

    fun get(
        network: Network,
        urlString: String,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS
    ): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (network.openConnection(url) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                defaultUseCaches = false
                instanceFollowRedirects = false
                // Important for ESP32's single-threaded WebServer so sockets close immediately.
                setRequestProperty("Connection", "close")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Accept", "text/plain")
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val body = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            }?.trim().orEmpty()

            if (code in 200..299) {
                HttpResult.Success(body)
            } else {
                HttpResult.Failure("HTTP $code${if (body.isNotBlank()) ": $body" else ""}", code)
            }
        } catch (e: Exception) {
            val detail = e.localizedMessage ?: e.javaClass.simpleName
            HttpResult.Failure(detail)
        } finally {
            connection?.disconnect()
        }
    }
}
