package com.example.voiceassistant.engine

import android.content.Context
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Opt-in Windows 11 LAN dispatch. This file is absent from the offline variant. */
class LanBridgeResponseEngine(context: Context) : ResponseEngine {
    private val settings = EngineSettings(context)
    override val id = "lan-bridge"
    override val displayName = "Windows 11 LAN bridge"

    override suspend fun respond(commandText: String, context: Context): EngineResult = withContext(Dispatchers.IO) {
        val selection = settings.read()
        val endpoint = try {
            validateLocalEndpoint(selection.bridgeEndpoint)
        } catch (error: Exception) {
            return@withContext EngineResult(error.message ?: "Invalid bridge endpoint", handled = false, engineId = id, error = true)
        }
        var connection: HttpURLConnection? = null
        try {
            connection = (endpoint.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2_000
                readTimeout = 20_000
                doOutput = true
                setFixedLengthStreamingMode(payload(commandText).size)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (selection.bridgeToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${selection.bridgeToken}")
                }
            }
            connection.outputStream.buffered().use { it.write(payload(commandText)) }
            val status = connection.responseCode
            val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                EngineResult("LAN bridge returned HTTP $status: ${body.take(240)}", handled = false, engineId = id, error = true)
            } else {
                val json = runCatching { JSONObject(body) }.getOrNull()
                val reply = listOf("response", "text", "reply")
                    .firstNotNullOfOrNull { key -> json?.optString(key)?.takeIf(String::isNotBlank) }
                    ?: body.trim()
                EngineResult(reply.ifBlank { "LAN bridge returned an empty response." }, engineId = id)
            }
        } catch (error: Exception) {
            EngineResult("LAN bridge failed: ${error.message}", handled = false, engineId = id, error = true)
        } finally {
            connection?.disconnect()
        }
    }

    private fun payload(commandText: String): ByteArray = JSONObject()
        .put("command", commandText.take(2_000))
        .put("source", "personal-offline-jarvis")
        .toString().toByteArray(Charsets.UTF_8)

    private fun validateLocalEndpoint(value: String): URI {
        val uri = URI(value.trim())
        require(uri.scheme == "http" || uri.scheme == "https") { "Bridge URL must use HTTP or HTTPS" }
        val host = uri.host?.lowercase() ?: throw IllegalArgumentException("Bridge URL needs a host")
        require(isLocalHost(host)) { "LAN bridge only accepts loopback, private-network or .local hosts" }
        return uri
    }

    private fun isLocalHost(host: String): Boolean {
        if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true
        val parts = host.split('.').mapNotNull(String::toIntOrNull)
        if (parts.size == 4) {
            return parts[0] == 10 || parts[0] == 127 ||
                (parts[0] == 192 && parts[1] == 168) ||
                (parts[0] == 172 && parts[1] in 16..31) ||
                (parts[0] == 169 && parts[1] == 254)
        }
        return host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")
    }
}
