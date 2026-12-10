package com.evchargecalculator.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * Minimal client for the unofficial My Renault API (Gigya login + Kamereon vehicle data),
 * modelled on https://github.com/hacf-fr/renault-api. Renault offers no public API, so this
 * may break whenever Renault changes its backend or API keys.
 */

/** Everything needed to call Kamereon again later; the password is never kept. */
data class RenaultSession(
    val loginToken: String,
    val personId: String,
    val accountId: String,
    val country: String
)

data class RenaultVehicle(val vin: String, val label: String)

data class RenaultBattery(
    val level: Int,
    val timestamp: String?,
    val autonomyKm: Int?
)

/**
 * Raw attributes of each status endpoint; null where the car or backend reported nothing.
 * Which values are present differs between models and from one request to the next.
 */
data class RenaultVehicleStatus(
    val battery: JsonObject?,
    val cockpit: JsonObject?,
    val hvac: JsonObject?,
    val chargeMode: JsonObject?,
    val location: JsonObject?,
    val lock: JsonObject?,
    val pressure: JsonObject?,
    /** `vehicleDetails` from the account's vehicle list. */
    val details: JsonObject?
)

data class RenaultLogin(val session: RenaultSession, val vehicles: List<RenaultVehicle>)

class RenaultException(val kind: Kind, message: String?) : Exception(message) {
    enum class Kind { INVALID_CREDENTIALS, SESSION_EXPIRED, NETWORK, NO_VEHICLE, API }
}

/** Sends one HTTP request and returns status code and body. Replaceable in tests. */
fun interface RenaultTransport {
    fun send(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String>
}

object UrlConnectionTransport : RenaultTransport {
    private const val TIMEOUT_MS = 15_000

    override fun send(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            connection.disconnect()
        }
    }
}

class RenaultApi(
    private val transport: RenaultTransport = UrlConnectionTransport,
    private val gigyaRoot: String = GIGYA_ROOT_EU,
    private val kamereonRoot: String = KAMEREON_ROOT_EU,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Debug builds only: receives Kamereon responses and Gigya error codes, never tokens. */
    private val debugLog: ((String) -> Unit)? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    // Gigya JWTs are requested with a 15 minute lifetime; reuse them for a little less.
    private data class CachedJwt(val loginToken: String, val jwt: String, val validUntil: Long)
    @Volatile private var cachedJwt: CachedJwt? = null

    suspend fun login(email: String, password: String, country: String): RenaultLogin = io {
        val apiKey = gigyaApiKey(country)
        val loginResponse = gigya(
            "accounts.login",
            mapOf("ApiKey" to apiKey, "loginID" to email.trim(), "password" to password),
            onError = { code, message ->
                if (code in INVALID_LOGIN_CODES) {
                    RenaultException(RenaultException.Kind.INVALID_CREDENTIALS, message)
                } else {
                    RenaultException(RenaultException.Kind.API, message)
                }
            }
        )
        val loginToken = loginResponse.obj("sessionInfo")?.string("cookieValue")
            ?: throw RenaultException(RenaultException.Kind.API, "Login response without session")

        val accountInfo = gigya(
            "accounts.getAccountInfo",
            mapOf("ApiKey" to apiKey, "login_token" to loginToken)
        )
        val personId = accountInfo.obj("data")?.string("personId")
            ?: throw RenaultException(RenaultException.Kind.API, "Account has no personId")

        val partialSession = RenaultSession(loginToken, personId, accountId = "", country = country)
        val person = kamereon(partialSession, "/commerce/v1/persons/$personId")
        val accounts = (person["accounts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val account = accounts.firstOrNull {
            it.string("accountType") == "MYRENAULT" && it.string("accountStatus") == "ACTIVE"
        } ?: accounts.firstOrNull { it.string("accountType") == "MYRENAULT" }
        val accountId = account?.string("accountId")
            ?: throw RenaultException(RenaultException.Kind.NO_VEHICLE, "No My Renault account")

        val session = partialSession.copy(accountId = accountId)
        val vehicles = fetchVehicles(session)
        if (vehicles.isEmpty()) throw RenaultException(RenaultException.Kind.NO_VEHICLE, null)
        RenaultLogin(session, vehicles)
    }

    suspend fun vehicles(session: RenaultSession): List<RenaultVehicle> = io { fetchVehicles(session) }

    suspend fun batteryStatus(session: RenaultSession, vin: String): RenaultBattery = io {
        val response = kamereon(
            session,
            "/commerce/v1/accounts/${session.accountId}/kamereon/kca/car-adapter/v2/cars/$vin/battery-status"
        )
        parseBatteryStatus(response)
    }

    /** Reads everything the car offers; endpoints without data are left out instead of failing. */
    suspend fun vehicleStatus(session: RenaultSession, vin: String): RenaultVehicleStatus = withContext(Dispatchers.IO) {
        val car = "/commerce/v1/accounts/${session.accountId}/kamereon/kca/car-adapter"
        var firstError: RenaultException? = null
        fun attributes(vararg paths: String): JsonObject? {
            for (path in paths) {
                try {
                    return kamereon(session, path).obj("data")?.obj("attributes")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RenaultException) {
                    // A stored token that is no longer accepted affects every endpoint.
                    if (e.kind == RenaultException.Kind.SESSION_EXPIRED) throw e
                    if (firstError == null) firstError = e
                } catch (e: IOException) {
                    if (firstError == null) firstError = RenaultException(RenaultException.Kind.NETWORK, e.message)
                } catch (e: Exception) {
                    if (firstError == null) firstError = RenaultException(RenaultException.Kind.API, e.message)
                }
            }
            return null
        }

        // The first request also fetches the JWT that the parallel requests then share.
        val battery = attributes("$car/v2/cars/$vin/battery-status")
        coroutineScope {
            val cockpit = async { attributes("$car/v1/cars/$vin/cockpit", "$car/v2/cars/$vin/cockpit") }
            val hvac = async { attributes("$car/v1/cars/$vin/hvac-status") }
            val chargeMode = async { attributes("$car/v1/cars/$vin/charge-mode") }
            val location = async { attributes("$car/v1/cars/$vin/location") }
            val lock = async { attributes("$car/v1/cars/$vin/lock-status") }
            val pressure = async { attributes("$car/v1/cars/$vin/pressure") }
            val details = async {
                try {
                    val response = kamereon(session, "/commerce/v1/accounts/${session.accountId}/vehicles")
                    (response["vehicleLinks"] as? JsonArray).orEmpty()
                        .mapNotNull { it as? JsonObject }
                        .firstOrNull { (it.string("vin") ?: it.obj("vehicleDetails")?.string("vin")) == vin }
                        ?.obj("vehicleDetails")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            val status = RenaultVehicleStatus(
                battery, cockpit.await(), hvac.await(), chargeMode.await(),
                location.await(), lock.await(), pressure.await(), details.await()
            )
            val nothing = listOf(
                status.battery, status.cockpit, status.hvac, status.chargeMode,
                status.location, status.lock, status.pressure, status.details
            ).all { it == null }
            if (nothing) throw firstError ?: RenaultException(RenaultException.Kind.API, "No data")
            status
        }
    }

    private fun fetchVehicles(session: RenaultSession): List<RenaultVehicle> {
        val response = kamereon(session, "/commerce/v1/accounts/${session.accountId}/vehicles")
        return (response["vehicleLinks"] as? JsonArray).orEmpty().mapNotNull { link ->
            val obj = link as? JsonObject ?: return@mapNotNull null
            val details = obj.obj("vehicleDetails")
            val vin = obj.string("vin") ?: details?.string("vin") ?: return@mapNotNull null
            val model = details?.obj("model")?.string("label")
            val plate = details?.string("registrationNumber")
            val label = listOf(model, plate).filterNot { it.isNullOrBlank() }.joinToString(" · ").ifEmpty { vin }
            RenaultVehicle(vin, label)
        }
    }

    private fun jwt(session: RenaultSession, forceRefresh: Boolean = false): String {
        val cached = cachedJwt
        if (!forceRefresh && cached != null && cached.loginToken == session.loginToken && clock() < cached.validUntil) {
            return cached.jwt
        }
        val response = gigya(
            "accounts.getJWT",
            mapOf(
                "ApiKey" to gigyaApiKey(session.country),
                "login_token" to session.loginToken,
                "fields" to "data.personId,data.gigyaDataCenter",
                "expiration" to "900"
            ),
            // Any Gigya error here means the stored login token is no longer accepted.
            onError = { _, message -> RenaultException(RenaultException.Kind.SESSION_EXPIRED, message) }
        )
        val token = response.string("id_token")
            ?: throw RenaultException(RenaultException.Kind.API, "No id_token in getJWT response")
        cachedJwt = CachedJwt(session.loginToken, token, clock() + JWT_REUSE_MS)
        return token
    }

    private fun gigya(
        method: String,
        params: Map<String, String>,
        onError: (Int, String?) -> RenaultException = { _, message ->
            RenaultException(RenaultException.Kind.API, message)
        }
    ): JsonObject {
        val body = params.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        val (code, text) = transport.send(
            "POST",
            "$gigyaRoot/$method",
            mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            body
        )
        val response = parseObject(text)
            ?: throw RenaultException(RenaultException.Kind.API, "HTTP $code")
        val errorCode = (response["errorCode"] as? JsonPrimitive)?.intOrNull ?: 0
        debugLog?.invoke("Gigya $method: HTTP $code, errorCode $errorCode")
        if (errorCode != 0) {
            val message = response.string("errorDetails") ?: response.string("errorMessage")
            throw onError(errorCode, message)
        }
        return response
    }

    private fun kamereon(session: RenaultSession, path: String): JsonObject {
        var retried = false
        while (true) {
            val (code, text) = transport.send(
                "GET",
                "$kamereonRoot$path?country=${encode(session.country)}",
                mapOf(
                    "Content-Type" to "application/vnd.api+json",
                    "apikey" to KAMEREON_API_KEY,
                    "x-gigya-id_token" to jwt(session, forceRefresh = retried)
                ),
                null
            )
            debugLog?.invoke("Kamereon $path: HTTP $code $text")
            if ((code == 401 || code == 403) && !retried) {
                retried = true
                continue
            }
            if (code !in 200..299) {
                throw RenaultException(RenaultException.Kind.API, kamereonError(text) ?: "HTTP $code")
            }
            return parseObject(text) ?: throw RenaultException(RenaultException.Kind.API, "Invalid response")
        }
    }

    private fun kamereonError(text: String): String? {
        val errors = parseObject(text)?.get("errors") as? JsonArray ?: return null
        val first = errors.firstOrNull() as? JsonObject ?: return null
        return first.string("errorMessage") ?: first.string("errorCode")
    }

    private fun parseObject(text: String): JsonObject? =
        runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RenaultException) {
            throw e
        } catch (e: IOException) {
            throw RenaultException(RenaultException.Kind.NETWORK, e.message)
        } catch (e: Exception) {
            throw RenaultException(RenaultException.Kind.API, e.message)
        }
    }

    companion object {
        const val GIGYA_ROOT_EU = "https://accounts.eu1.gigya.com"
        const val KAMEREON_ROOT_EU = "https://api-wired-prod-1-euw1.wrd-aws.com"
        private const val KAMEREON_API_KEY = "YjkKtHmGfaceeuExUDKGxrLZGGvtVS0J"
        private const val GIGYA_KEY_EU = "3_VgdkgtIRH3AdHvJm-cjV2ug2EFE0lxt0IJzMC4MFqZjFpn_GYFXVdNZ19L7wZX0N"
        private const val GIGYA_KEY_LU = "3_zt44Wl_wT9mnqn-BHrR19PvXj3wYRPQKLcPbGWawlatFR837KdxSZZStbBTDaqnb"
        private const val JWT_REUSE_MS = 13 * 60 * 1000L

        /** Gigya: 403042 invalid login ID or password, 403047 login ID does not exist. */
        private val INVALID_LOGIN_CODES = setOf(403042, 403047)

        /** European countries served by the EU backend (Kamereon `country` parameter). */
        val SUPPORTED_COUNTRIES = listOf(
            "AT", "BE", "CH", "CZ", "DE", "DK", "ES", "FI", "FR", "GB", "HR", "HU", "IE",
            "IT", "LU", "NL", "NO", "PL", "PT", "RO", "SE", "SI", "SK"
        )

        fun gigyaApiKey(country: String): String = if (country == "LU") GIGYA_KEY_LU else GIGYA_KEY_EU

        fun parseBatteryStatus(response: JsonObject): RenaultBattery {
            val attributes = response.obj("data")?.obj("attributes")
                ?: throw RenaultException(RenaultException.Kind.API, "No battery data")
            val level = (attributes["batteryLevel"] as? JsonPrimitive)?.doubleOrNull
                ?.takeIf { it.isFinite() && it in 0.0..100.0 }
                ?: throw RenaultException(RenaultException.Kind.API, "Car did not report a battery level")
            return RenaultBattery(
                level = level.roundToInt(),
                timestamp = attributes.string("timestamp"),
                autonomyKm = (attributes["batteryAutonomy"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()
            )
        }

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
