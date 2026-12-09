package com.evchargecalculator.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.net.SocketTimeoutException
import java.net.ConnectException

/** Result of the connection test in Settings; stored by name, shown with localized text. */
enum class GoEConnectionStatus { UNTESTED, TESTING, CONNECTED, REFUSED, TIMEOUT, FAILED }

data class GoEChargerResult<T>(
    val success: Boolean,
    val data: T?,
    val error: String?
)

data class GoEChargerLimitUpdate(
    val confirmed: Boolean,
    val readback: GoEChargerResult<Double>,
    val error: String?
)

class GoEChargerApi {
    private val json = Json { ignoreUnknownKeys = true }
    private val timeoutMs = 5000 // 5 second timeout
    
    suspend fun testConnection(ipAddress: String): GoEConnectionStatus = withContext(Dispatchers.IO) {
        if (ipAddress.isBlank()) return@withContext GoEConnectionStatus.FAILED
        try {
            val connection = URL("http://${ipAddress.trim()}/api/status?filter=car,typ").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.useCaches = false
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext GoEConnectionStatus.FAILED
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                // Anything that is not a JSON object is not a go-e API v2 reply
                if (json.parseToJsonElement(response) is JsonObject) {
                    GoEConnectionStatus.CONNECTED
                } else {
                    GoEConnectionStatus.FAILED
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ConnectException) {
            GoEConnectionStatus.REFUSED
        } catch (e: SocketTimeoutException) {
            GoEConnectionStatus.TIMEOUT
        } catch (e: Exception) {
            GoEConnectionStatus.FAILED
        }
    }

    suspend fun readEnergyLimit(ipAddress: String): GoEChargerResult<Double> {
        val response = requestLimit(ipAddress, "status?filter=dwo")
        if (!response.success) return GoEChargerResult(false, null, response.error)

        val value = response.data?.get("dwo")
        if (value == JsonNull) return GoEChargerResult(true, null, null)
        val energyWh = (value as? JsonPrimitive)?.doubleOrNull
        return if (energyWh != null && energyWh.isFinite() && energyWh >= 0) {
            GoEChargerResult(true, energyWh, null)
        } else {
            GoEChargerResult(false, null, "Invalid or missing dwo in charger status")
        }
    }

    suspend fun setEnergyLimit(ipAddress: String, energyWh: Int): GoEChargerLimitUpdate {
        require(energyWh > 0)
        for (attempt in 1..3) {
            val write = requestLimit(ipAddress, "set?dwo=$energyWh")
            // A timeout or unexpected reply can occur after the charger applied the value.
            val readback = readEnergyLimit(ipAddress)
            if (readback.success && readback.data == energyWh.toDouble()) {
                return GoEChargerLimitUpdate(true, readback, null)
            }
            if (attempt == 3) {
                val acknowledgement = write.data?.get("dwo")
                val writeError = write.error ?: (acknowledgement as? JsonPrimitive)
                    ?.takeIf { it.isString }?.content
                return GoEChargerLimitUpdate(false, readback, writeError ?: readback.error)
            }
            delay(500)
        }
        error("No write attempts completed")
    }

    private suspend fun requestLimit(
        ipAddress: String,
        endpoint: String
    ): GoEChargerResult<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val url = URL("http://${ipAddress.trim()}/api/$endpoint")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.useCaches = false
                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_OK) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val body = json.parseToJsonElement(response) as JsonObject
                    GoEChargerResult(true, body, null)
                } else {
                    GoEChargerResult(false, null, "HTTP $code")
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GoEChargerResult(false, null, e.message)
        }
    }


}
