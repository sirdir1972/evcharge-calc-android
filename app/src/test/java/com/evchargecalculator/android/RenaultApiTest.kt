package com.evchargecalculator.android

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RenaultApiTest {
    private class FakeBackend(val routes: (method: String, url: String, headers: Map<String, String>, body: String?) -> Pair<Int, String>) : RenaultTransport {
        val calls = mutableListOf<String>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
            calls += url.substringAfter("://").substringAfter('/').substringBefore('?')
            return routes(method, url, headers, body)
        }
    }

    private val session = RenaultSession("login-token", "person-1", "account-1", "DE")

    private fun happyRoutes(batteryCode: () -> Int = { 200 }): (String, String, Map<String, String>, String?) -> Pair<Int, String> =
        { _, url, headers, body ->
            when {
                url.endsWith("/accounts.login") -> {
                    assertTrue(body!!.contains("loginID=me%40example.com"))
                    assertTrue(body.contains("password=p%26ss"))
                    200 to """{"errorCode":0,"sessionInfo":{"cookieValue":"login-token"}}"""
                }
                url.endsWith("/accounts.getAccountInfo") -> 200 to """{"errorCode":0,"data":{"personId":"person-1"}}"""
                url.endsWith("/accounts.getJWT") -> 200 to """{"errorCode":0,"id_token":"jwt-1"}"""
                url.contains("/persons/person-1") -> {
                    assertEquals("jwt-1", headers["x-gigya-id_token"])
                    assertTrue(url.endsWith("?country=DE"))
                    200 to """{"accounts":[
                        {"accountId":"sfdc","accountType":"SFDC","accountStatus":"ACTIVE"},
                        {"accountId":"account-1","accountType":"MYRENAULT","accountStatus":"ACTIVE"}]}"""
                }
                url.contains("/accounts/account-1/vehicles") -> 200 to """{"vehicleLinks":[
                    {"vin":"VF1AAA","vehicleDetails":{"model":{"label":"ZOE"},"registrationNumber":"B-XY 123"}},
                    {"vin":"VF1BBB","vehicleDetails":{}}]}"""
                url.contains("/cars/VF1AAA/battery-status") -> batteryCode() to
                    """{"data":{"attributes":{"timestamp":"2026-12-09T08:15:00Z","batteryLevel":63,"batteryAutonomy":180}}}"""
                else -> 404 to "{}"
            }
        }

    @Test
    fun loginReturnsSessionAndVehicles() = runBlocking {
        val backend = FakeBackend(happyRoutes())
        val login = RenaultApi(backend).login(" me@example.com ", "p&ss", "DE")
        assertEquals(session, login.session)
        assertEquals(listOf(RenaultVehicle("VF1AAA", "ZOE · B-XY 123"), RenaultVehicle("VF1BBB", "VF1BBB")), login.vehicles)
    }

    @Test
    fun readsBatteryAndReusesJwt() = runBlocking {
        val backend = FakeBackend(happyRoutes())
        val api = RenaultApi(backend)
        assertEquals(RenaultBattery(63, "2026-12-09T08:15:00Z", 180), api.batteryStatus(session, "VF1AAA"))
        api.batteryStatus(session, "VF1AAA")
        assertEquals(1, backend.calls.count { it.endsWith("accounts.getJWT") })
    }

    @Test
    fun refreshesJwtOnceWhenKamereonRejectsIt() = runBlocking {
        var batteryCalls = 0
        val backend = FakeBackend(happyRoutes { if (++batteryCalls == 1) 401 else 200 })
        assertEquals(63, RenaultApi(backend).batteryStatus(session, "VF1AAA").level)
        assertEquals(2, backend.calls.count { it.endsWith("accounts.getJWT") })
    }

    @Test
    fun wrongPasswordIsReported() = runBlocking {
        val backend = FakeBackend { _, _, _, _ ->
            200 to """{"errorCode":403042,"errorDetails":"invalid loginID or password"}"""
        }
        assertKind(RenaultException.Kind.INVALID_CREDENTIALS) { RenaultApi(backend).login("a@b.c", "x", "DE") }
    }

    @Test
    fun rejectedLoginTokenMeansSessionExpired() = runBlocking {
        val backend = FakeBackend { _, _, _, _ -> 200 to """{"errorCode":403005,"errorMessage":"Unauthorized user"}""" }
        assertKind(RenaultException.Kind.SESSION_EXPIRED) { RenaultApi(backend).batteryStatus(session, "VF1AAA") }
    }

    @Test
    fun missingBatteryLevelIsAnError() {
        val response = Json.parseToJsonElement("""{"data":{"attributes":{"timestamp":"x"}}}""") as JsonObject
        try {
            RenaultApi.parseBatteryStatus(response)
            fail("Expected RenaultException")
        } catch (e: RenaultException) {
            assertEquals(RenaultException.Kind.API, e.kind)
        }
    }

    @Test
    fun luxembourgUsesItsOwnGigyaKey() {
        assertTrue(RenaultApi.gigyaApiKey("LU") != RenaultApi.gigyaApiKey("DE"))
    }

    private suspend fun assertKind(kind: RenaultException.Kind, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected RenaultException $kind")
        } catch (e: RenaultException) {
            assertEquals(kind, e.kind)
        }
    }
}
