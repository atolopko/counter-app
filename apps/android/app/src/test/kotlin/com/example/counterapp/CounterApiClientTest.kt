package com.example.counterapp

import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.CreateCounterRequestDto
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.UpdateCounterRequestDto
import com.example.counterapp.data.UpdateEventLogRequestDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CounterApiClientTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @Test
    fun attachesBearerTokenAndForceRefreshesOnceOn401PreservingIdempotencyKey() = runTest(testDispatcher) {
        val tokenRequests = mutableListOf<Boolean>()
        val seenAuthHeaders = mutableListOf<String?>()
        val seenIdempotencyKeys = mutableListOf<String?>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val auth = req.header("Authorization")
                seenAuthHeaders += auth
                seenIdempotencyKeys += req.header("Idempotency-Key")

                if (auth == "Bearer expired-token") {
                    jsonResponse(
                        chain,
                        401,
                        """{"error":{"code":"INVALID_TOKEN","message":"Invalid or expired Firebase ID token"}}"""
                    )
                } else {
                    jsonResponse(
                        chain,
                        200,
                        """
                        {
                          "counter": $SAMPLE_COUNTER_JSON,
                          "log": $SAMPLE_LOG_JSON,
                          "idempotentReplay": false
                        }
                        """.trimIndent()
                    )
                }
            }
            .build()

        val client = CounterApiClient(
            configProvider = { ServerConfig(baseUrl = ServerConfig.CLOUD_PROD_URL, authMode = AndroidAuthMode.FIREBASE) },
            idTokenProvider = { forceRefresh ->
                tokenRequests += forceRefresh
                if (forceRefresh) "refreshed-token" else "expired-token"
            },
            http = mockHttp,
            ioDispatcher = testDispatcher
        )

        val result = client.incrementCounter(
            id = "c1111111-1111-4111-8111-111111111111",
            amount = 10,
            idempotencyKey = "idem-123"
        )

        assertEquals(25, result.counter.currentCount)
        assertEquals(10, result.log.amountChanged)
        assertFalse(result.idempotentReplay)
        assertEquals(listOf(false, true), tokenRequests)
        assertEquals(listOf("Bearer expired-token", "Bearer refreshed-token"), seenAuthHeaders)
        assertEquals(listOf("idem-123", "idem-123"), seenIdempotencyKeys)
    }

    @Test
    fun throwsNotSignedInWithoutCallingNetworkWhenFirebaseTokenMissing() = runTest(testDispatcher) {
        var networkCalled = false
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalled = true
                jsonResponse(chain, 200, SAMPLE_ME_JSON)
            }
            .build()

        val client = CounterApiClient(
            configProvider = { ServerConfig() },
            idTokenProvider = { null },
            http = mockHttp,
            ioDispatcher = testDispatcher
        )

        try {
            client.getMe()
            fail("Expected ApiClientException when not signed in")
        } catch (e: ApiClientException) {
            assertEquals(401, e.statusCode)
            assertEquals("NOT_SIGNED_IN", e.errorCode)
        }
        assertFalse(networkCalled)
    }

    @Test
    fun sendsDevEmailHeaderAndNoAuthorizationInDevMode() = runTest(testDispatcher) {
        var capturedDevHeader: String? = null
        var capturedAuthHeader: String? = null

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedDevHeader = req.header("X-Dev-User-Email")
                capturedAuthHeader = req.header("Authorization")
                jsonResponse(chain, 200, SAMPLE_ME_JSON)
            }
            .build()

        val client = CounterApiClient(
            configProvider = {
                ServerConfig(
                    baseUrl = ServerConfig.DEFAULT_LOCAL_URL,
                    authMode = AndroidAuthMode.DEV,
                    devEmail = "atolopko@gmail.com"
                )
            },
            http = mockHttp,
            ioDispatcher = testDispatcher
        )

        val me = client.getMe()
        assertEquals("atolopko@gmail.com", me.user.email)
        assertEquals("dev", me.authMode)
        assertEquals("atolopko@gmail.com", capturedDevHeader)
        assertNull(capturedAuthHeader)
    }

    @Test
    fun parsesApiErrorEnvelopeOnNon2xxResponse() = runTest(testDispatcher) {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                jsonResponse(
                    chain,
                    403,
                    """{"error":{"code":"USER_NOT_ALLOWLISTED","message":"Account is not allowlisted","requestId":"req-99"}}"""
                )
            }
            .build()

        val client = CounterApiClient(
            configProvider = { ServerConfig(authMode = AndroidAuthMode.DEV) },
            http = mockHttp,
            ioDispatcher = testDispatcher
        )

        try {
            client.listCounters()
            fail("Expected ApiClientException")
        } catch (e: ApiClientException) {
            assertEquals(403, e.statusCode)
            assertEquals("USER_NOT_ALLOWLISTED", e.errorCode)
            assertEquals("Account is not allowlisted", e.message)
        }
    }

    @Test
    fun serializesAndDeserializesCountersAndLogsEndpoints() = runTest(testDispatcher) {
        val seenPaths = mutableListOf<String>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                seenPaths += "${req.method} $path"
                when {
                    req.method == "GET" && path == "/api/v1/counters" -> {
                        jsonResponse(
                            chain,
                            200,
                            """{"counters":[$SAMPLE_COUNTER_SUMMARY_JSON]}"""
                        )
                    }
                    req.method == "POST" && path.endsWith("/undo") -> {
                        jsonResponse(
                            chain,
                            200,
                            """{"counter":$SAMPLE_COUNTER_JSON,"undoneLog":$SAMPLE_LOG_JSON}"""
                        )
                    }
                    req.method == "PATCH" && path.contains("/logs/") -> {
                        jsonResponse(
                            chain,
                            200,
                            """{"counter":$SAMPLE_COUNTER_JSON,"log":$SAMPLE_LOG_JSON}"""
                        )
                    }
                    else -> jsonResponse(chain, 404, """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
            .build()

        val client = CounterApiClient(
            configProvider = { ServerConfig(baseUrl = ServerConfig.DEFAULT_LOCAL_URL, authMode = AndroidAuthMode.DEV) },
            http = mockHttp,
            ioDispatcher = testDispatcher
        )

        val counters = client.listCounters(dayStartMs = 1_700_000_000_000L)
        assertEquals(1, counters.size)
        assertEquals("Pushups", counters[0].name)
        assertEquals(10, counters[0].addedToday)
        assertNotNull(counters[0].latestLog)

        val undo = client.undoCounter("c1111111-1111-4111-8111-111111111111")
        assertEquals(10, undo.undoneLog?.amountChanged)

        val logEdit = client.updateCounterLog(
            counterId = "c1111111-1111-4111-8111-111111111111",
            logId = "l1111111-1111-4111-8111-111111111111",
            request = UpdateEventLogRequestDto(amountChanged = 15)
        )
        assertEquals(25, logEdit.counter.currentCount)

        assertTrue(seenPaths.contains("GET /api/v1/counters"))
        assertTrue(seenPaths.contains("POST /api/v1/counters/c1111111-1111-4111-8111-111111111111/undo"))
        assertTrue(seenPaths.contains("PATCH /api/v1/counters/c1111111-1111-4111-8111-111111111111/logs/l1111111-1111-4111-8111-111111111111"))
    }

    @Test
    fun serializesAndDeserializesIncrementStepOnCreateAndUpdate() = runTest(testDispatcher) {
        val bodies = mutableListOf<String>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                bodies += buf.readUtf8()
                val path = req.url.encodedPath
                when {
                    req.method == "POST" && path == "/api/v1/counters" -> {
                        jsonResponse(
                            chain,
                            201,
                            SAMPLE_COUNTER_JSON.replace("\"lastIncrementAmount\": 10,", "\"lastIncrementAmount\": 25, \"incrementStep\": 5,")
                        )
                    }
                    req.method == "PATCH" && path == "/api/v1/counters/c1111111-1111-4111-8111-111111111111" -> {
                        jsonResponse(chain, 200, SAMPLE_COUNTER_JSON)
                    }
                    else -> jsonResponse(chain, 404, """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
            .build()

        val client = CounterApiClient(
            configProvider = { ServerConfig(baseUrl = ServerConfig.DEFAULT_LOCAL_URL, authMode = AndroidAuthMode.DEV) },
            http = mockHttp,
            ioDispatcher = testDispatcher
        )

        val created = client.createCounter(
            CreateCounterRequestDto(name = "Pushups", lastIncrementAmount = 25, incrementStep = 5)
        )
        assertEquals(25, created.lastIncrementAmount)
        assertEquals(5, created.incrementStep)
        assertTrue(bodies[0].contains("\"incrementStep\":5"))

        // Omitting incrementStep in update omits it from JSON; server response without incrementStep defaults to 1
        val updated = client.updateCounter(
            id = "c1111111-1111-4111-8111-111111111111",
            request = UpdateCounterRequestDto(name = "Pushups")
        )
        assertEquals(1, updated.incrementStep)
        assertFalse(bodies[1].contains("incrementStep"))
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val SAMPLE_ME_JSON = """
            {
              "user": {
                "id": "u1111111-1111-4111-8111-111111111111",
                "email": "atolopko@gmail.com",
                "displayName": "Andrew",
                "isAdmin": true,
                "isActive": true,
                "createdAt": "2026-01-01T00:00:00.000Z",
                "updatedAt": "2026-01-01T00:00:00.000Z"
              },
              "authMode": "dev"
            }
        """.trimIndent()

        private val SAMPLE_LOG_JSON = """
            {
              "id": "l1111111-1111-4111-8111-111111111111",
              "counterId": "c1111111-1111-4111-8111-111111111111",
              "seq": 1,
              "timestampMs": 1700000000000,
              "occurredAt": "2023-11-14T22:13:20.000Z",
              "amountChanged": 10,
              "resultingCount": 25,
              "createdAt": "2023-11-14T22:13:20.000Z"
            }
        """.trimIndent()

        private val SAMPLE_COUNTER_JSON = """
            {
              "id": "c1111111-1111-4111-8111-111111111111",
              "userId": "u1111111-1111-4111-8111-111111111111",
              "name": "Pushups",
              "currentCount": 25,
              "lastIncrementAmount": 10,
              "isExpanded": true,
              "sortOrder": 0,
              "createdAt": "2026-01-01T00:00:00.000Z",
              "updatedAt": "2026-01-01T00:00:00.000Z"
            }
        """.trimIndent()

        private val SAMPLE_COUNTER_SUMMARY_JSON = """
            {
              "id": "c1111111-1111-4111-8111-111111111111",
              "userId": "u1111111-1111-4111-8111-111111111111",
              "name": "Pushups",
              "currentCount": 25,
              "lastIncrementAmount": 10,
              "isExpanded": true,
              "sortOrder": 0,
              "createdAt": "2026-01-01T00:00:00.000Z",
              "updatedAt": "2026-01-01T00:00:00.000Z",
              "addedToday": 10,
              "latestLog": $SAMPLE_LOG_JSON
            }
        """.trimIndent()

        private fun jsonResponse(chain: Interceptor.Chain, code: Int, body: String): Response {
            return Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "Error")
                .body(body.toResponseBody(JSON_MEDIA_TYPE))
                .build()
        }
    }
}
