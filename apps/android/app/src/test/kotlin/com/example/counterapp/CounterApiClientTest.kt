package com.example.counterapp

import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.BulkMigrationRequestDto
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.MigrationCounterInputDto
import com.example.counterapp.data.MigrationLogInputDto
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.TextImportRequestDto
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
    fun serializesAndDeserializesCountersLogsMigrationAndTextEndpoints() = runTest(testDispatcher) {
        val seenPaths = mutableListOf<String>()
        var migrationIdempotencyKey: String? = null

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
                    req.method == "POST" && path == "/api/v1/migrations/import" -> {
                        migrationIdempotencyKey = req.header("Idempotency-Key")
                        jsonResponse(
                            chain,
                            201,
                            """
                            {
                              "idempotentReplay": false,
                              "clientMigrationId": "mig-001",
                              "countersImported": 1,
                              "eventsImported": 1,
                              "migratedCounters": 1,
                              "skippedCounters": 0,
                              "migratedLogs": 1,
                              "skippedLogs": 0,
                              "counters": [$SAMPLE_COUNTER_JSON]
                            }
                            """.trimIndent()
                        )
                    }
                    req.method == "POST" && path == "/api/v1/import/text" -> {
                        jsonResponse(
                            chain,
                            200,
                            """{"importedByCounter":{"Pushups":3},"totalLogsImported":3}"""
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

        val migration = client.importBulkMigration(
            BulkMigrationRequestDto(
                clientMigrationId = "mig-001",
                sourceAppVersion = "1.0",
                counters = listOf(
                    MigrationCounterInputDto(
                        legacyCounterId = 1L,
                        name = "Pushups",
                        currentCount = 25,
                        logs = listOf(
                            MigrationLogInputDto(
                                legacyLogId = 10L,
                                timestampMs = 1_700_000_000_000L,
                                amountChanged = 10,
                                resultingCount = 25
                            )
                        )
                    )
                )
            )
        )
        assertEquals("mig-001", migrationIdempotencyKey)
        assertEquals(1, migration.migratedCounters)
        assertEquals(1, migration.migratedLogs)

        val textImport = client.importText(TextImportRequestDto(text = "Pushups\n01/01/26 10 20 30"))
        assertEquals(3, textImport.totalLogsImported)
        assertEquals(3, textImport.importedByCounter["Pushups"])
        assertTrue(seenPaths.contains("GET /api/v1/counters"))
        assertTrue(seenPaths.contains("POST /api/v1/migrations/import"))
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
