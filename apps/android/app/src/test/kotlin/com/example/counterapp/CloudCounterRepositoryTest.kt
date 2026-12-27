package com.example.counterapp

import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.ServerConfig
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudCounterRepositoryTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @Test
    fun fetchesCountersAndGeneratesFreshIdempotencyKeyPerIncrement() = runTest(testDispatcher) {
        val seenIdempotencyKeys = mutableListOf<String?>()
        var nextKey = 0

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    req.method == "GET" && path == "/api/v1/counters" -> {
                        assertEquals("1700000000000", req.url.queryParameter("dayStartMs"))
                        jsonResponse(chain, 200, """{"counters":[$SAMPLE_SUMMARY_JSON]}""")
                    }
                    req.method == "POST" && path == "/api/v1/counters/$COUNTER_ID/increment" -> {
                        seenIdempotencyKeys += req.header("Idempotency-Key")
                        jsonResponse(
                            chain,
                            200,
                            """{"counter":$SAMPLE_COUNTER_JSON,"log":$SAMPLE_LOG_JSON,"idempotentReplay":false}"""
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
        val repository = CloudCounterRepository(
            apiClient = client,
            idempotencyKeyGenerator = { "idem-${++nextKey}" }
        )

        val summaries = repository.fetchCounters(dayStartMs = 1_700_000_000_000L)
        assertEquals(1, summaries.size)
        assertEquals(COUNTER_ID, summaries[0].counter.id)
        assertEquals("Pushups", summaries[0].counter.name)
        assertEquals(10, summaries[0].addedToday)
        assertNotNull(summaries[0].latestLog)
        assertEquals(1_700_000_000_123L, summaries[0].latestLog?.timestamp)

        val first = repository.incrementCounter(COUNTER_ID, 10)
        val second = repository.incrementCounter(COUNTER_ID, 10)
        assertEquals(25, first.counter.currentCount)
        assertEquals(25, second.counter.currentCount)
        assertEquals(listOf("idem-1", "idem-2"), seenIdempotencyKeys)
    }

    @Test
    fun losslessJsonExportAndImportPreserveExactMillisecondTimestamps() = runTest(testDispatcher) {
        var capturedImportBody = ""

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    req.method == "GET" && path == "/api/v1/export/json" -> {
                        jsonResponse(
                            chain,
                            200,
                            """
                            {
                              "schemaVersion": 1,
                              "exportedAt": "2026-01-02T03:04:05.678Z",
                              "exportedAtMs": 1767323045678,
                              "counters": [
                                {
                                  "name": "Pushups",
                                  "currentCount": 25,
                                  "lastIncrementAmount": 10,
                                  "isExpanded": true,
                                  "sortOrder": 0,
                                  "logs": [
                                    {"seq": 1, "timestampMs": 1700000000123, "amountChanged": 15, "resultingCount": 15},
                                    {"seq": 2, "timestampMs": 1700000000456, "amountChanged": 10, "resultingCount": 25}
                                  ]
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                    }
                    req.method == "POST" && path == "/api/v1/import/json" -> {
                        val buffer = Buffer()
                        req.body?.writeTo(buffer)
                        capturedImportBody = buffer.readUtf8()
                        jsonResponse(
                            chain,
                            201,
                            """{"countersImported":1,"eventsImported":2,"counters":[$SAMPLE_COUNTER_JSON]}"""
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
        val repository = CloudCounterRepository(apiClient = client)

        val exportedJson = repository.exportLosslessJson()
        assertTrue(exportedJson.contains("1700000000123"))
        assertTrue(exportedJson.contains("1700000000456"))

        val importedSummary = repository.importLosslessJson(exportedJson)
        assertEquals(mapOf("Pushups" to 2), importedSummary)
        assertTrue(capturedImportBody.contains("1700000000123"))
        assertTrue(capturedImportBody.contains("1700000000456"))
    }

    @Test
    fun legacyTextExportAndImportForwardTimezoneOffsetMinutes() = runTest(testDispatcher) {
        var capturedExportOffset: String? = null
        var capturedImportBody = ""

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    req.method == "GET" && path == "/api/v1/export/text" -> {
                        capturedExportOffset = req.url.queryParameter("timezoneOffsetMinutes")
                        jsonResponse(chain, 200, """{"text":"Pushups\n01/01/26 10 15"}""")
                    }
                    req.method == "POST" && path == "/api/v1/import/text" -> {
                        val buffer = Buffer()
                        req.body?.writeTo(buffer)
                        capturedImportBody = buffer.readUtf8()
                        jsonResponse(
                            chain,
                            200,
                            """{"importedByCounter":{"Pushups":2},"totalLogsImported":2}"""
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
        val repository = CloudCounterRepository(
            apiClient = client,
            timezoneOffsetMinutesProvider = { -300 }
        )

        val text = repository.exportLegacyText()
        assertEquals("Pushups\n01/01/26 10 15", text)
        assertEquals("-300", capturedExportOffset)

        val summary = repository.importLegacyText(text)
        assertEquals(mapOf("Pushups" to 2), summary)
        assertTrue(capturedImportBody.contains("-300"))
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val COUNTER_ID = "c1111111-1111-4111-8111-111111111111"

        private val SAMPLE_LOG_JSON = """
            {
              "id": "l1111111-1111-4111-8111-111111111111",
              "counterId": "$COUNTER_ID",
              "seq": 2,
              "timestampMs": 1700000000123,
              "occurredAt": "2023-11-14T22:13:20.123Z",
              "amountChanged": 10,
              "resultingCount": 25,
              "createdAt": "2023-11-14T22:13:20.123Z"
            }
        """.trimIndent()

        private val SAMPLE_COUNTER_JSON = """
            {
              "id": "$COUNTER_ID",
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

        private val SAMPLE_SUMMARY_JSON = """
            {
              "id": "$COUNTER_ID",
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
