package com.evchargecalculator.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class GoEChargerApiTest {
    @Test
    fun confirmsReadbackEvenWhenWriteReplyFails() = runBlocking {
        withCharger({ path ->
            if (path == "/api/set?dwo=2300") 500 to "{}" else 200 to """{"dwo":2300.0}"""
        }) { address, requests ->
            val result = GoEChargerApi().setEnergyLimit(address, 2300)
            assertTrue(result.confirmed)
            assertEquals(2300.0, result.readback.data)
            assertEquals(listOf("/api/set?dwo=2300", "/api/status?filter=dwo"), requests)
        }
    }

    @Test
    fun retriesUntilLimitMatches() = runBlocking {
        var writes = 0
        withCharger({ path ->
            if (path == "/api/set?dwo=2300") {
                writes++
                200 to """{"dwo":true}"""
            } else {
                200 to if (writes == 3) """{"dwo":2300}""" else """{"dwo":1500}"""
            }
        }) { address, requests ->
            assertTrue(GoEChargerApi().setEnergyLimit(address, 2300).confirmed)
            assertEquals(3, requests.count { it == "/api/set?dwo=2300" })
            assertEquals(3, requests.count { it == "/api/status?filter=dwo" })
        }
    }

    @Test
    fun stopsAfterThreeAttemptsAndKeepsActualLimit() = runBlocking {
        withCharger({ path ->
            if (path == "/api/set?dwo=2300") 200 to """{"dwo":true}""" else 200 to """{"dwo":1500}"""
        }) { address, requests ->
            val result = GoEChargerApi().setEnergyLimit(address, 2300)
            assertFalse(result.confirmed)
            assertEquals(1500.0, result.readback.data)
            assertEquals(6, requests.size)
        }
    }

    @Test
    fun distinguishesDisabledFromMissingLimit() = runBlocking {
        val body = AtomicReference("""{"dwo":null}""")
        withCharger({ 200 to body.get() }) { address, _ ->
            val api = GoEChargerApi()
            val disabled = api.readEnergyLimit(address)
            assertTrue(disabled.success)
            assertNull(disabled.data)
            body.set("{}")
            assertFalse(api.readEnergyLimit(address).success)
        }
    }

    private suspend fun withCharger(
        reply: (String) -> Pair<Int, String>,
        test: suspend (String, List<String>) -> Unit
    ) {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (server.isClosed) break else throw e
                }
                socket.use {
                    val reader = socket.getInputStream().bufferedReader()
                    val path = reader.readLine().split(" ")[1]
                    while (!reader.readLine().isNullOrEmpty()) {
                        // Consume the remaining HTTP request headers.
                    }
                    requests.add(path)
                    val (status, body) = reply(path)
                    val bytes = body.toByteArray()
                    val output = socket.getOutputStream()
                    val headers = "HTTP/1.1 $status Response\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    output.write(headers.toByteArray())
                    output.write(bytes)
                    output.flush()
                }
            }
        }
        try {
            test("127.0.0.1:${server.localPort}", requests)
        } finally {
            server.close()
            worker.join()
        }
    }
}
