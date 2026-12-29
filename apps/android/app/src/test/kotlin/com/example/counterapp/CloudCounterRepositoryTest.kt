package com.example.counterapp

import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.PatchField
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals(5, summaries[0].counter.incrementStep)
        assertEquals(10, summaries[0].addedToday)
        assertNotNull(summaries[0].latestLog)
        assertEquals(1_700_000_000_123L, summaries[0].latestLog?.timestamp)

        val first = repository.incrementCounter(COUNTER_ID, 10)
        val second = repository.incrementCounter(COUNTER_ID, 10)
        val explicit = repository.incrementCounter(
            counterId = COUNTER_ID,
            amount = 10,
            timestampMs = 1_700_000_000_999L,
            idempotencyKey = "client-evt-explicit"
        )
        assertEquals(25, first.counter.currentCount)
        assertEquals(5, first.counter.incrementStep)
        assertEquals(25, second.counter.currentCount)
        assertEquals(25, explicit.counter.currentCount)
        assertEquals(listOf("idem-1", "idem-2", "client-evt-explicit"), seenIdempotencyKeys)
    }

    @Test
    fun addAndUpdateCounterThreadIncrementStepThroughApiClient() = runTest(testDispatcher) {
        var capturedCreateBody = ""
        var capturedPatchBody = ""

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val bodyBuf = Buffer()
                req.body?.writeTo(bodyBuf)
                val bodyStr = bodyBuf.readUtf8()
                when {
                    req.method == "POST" && path == "/api/v1/counters" -> {
                        capturedCreateBody = bodyStr
                        jsonResponse(chain, 201, SAMPLE_COUNTER_JSON)
                    }
                    req.method == "PATCH" && path == "/api/v1/counters/$COUNTER_ID" -> {
                        capturedPatchBody = bodyStr
                        jsonResponse(
                            chain,
                            200,
                            SAMPLE_COUNTER_JSON.replace("\"lastIncrementAmount\": 10", "\"lastIncrementAmount\": 30")
                                .replace("\"incrementStep\": 5", "\"incrementStep\": 7")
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

        val created = repository.addCounter(name = "Pushups", initialIncrement = 25, incrementStep = 5)
        assertEquals(5, created.incrementStep)
        assertTrue(capturedCreateBody.contains("\"lastIncrementAmount\":25"))
        assertTrue(capturedCreateBody.contains("\"incrementStep\":5"))

        val updated = repository.updateCounter(
            counterId = COUNTER_ID,
            lastIncrementAmount = 30,
            incrementStep = 7
        )
        assertEquals(30, updated.lastIncrementAmount)
        assertEquals(7, updated.incrementStep)
        assertTrue(capturedPatchBody.contains("\"lastIncrementAmount\":30"))
        assertTrue(capturedPatchBody.contains("\"incrementStep\":7"))
    }

    @Test
    fun fetchAddAndUpdateCounterThreadGoalsAndPeriodBoundaries() = runTest(testDispatcher) {
        var capturedCreateBody = ""
        val capturedPatchBodies = mutableListOf<String>()
        var capturedQuery = ""

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val bodyBuf = Buffer()
                req.body?.writeTo(bodyBuf)
                val bodyStr = bodyBuf.readUtf8()
                when {
                    req.method == "GET" && path == "/api/v1/counters" -> {
                        capturedQuery = req.url.query.orEmpty()
                        jsonResponse(chain, 200, """{"counters":[$SAMPLE_GOALS_SUMMARY_JSON]}""")
                    }
                    req.method == "POST" && path == "/api/v1/counters" -> {
                        capturedCreateBody = bodyStr
                        jsonResponse(chain, 201, SAMPLE_GOALS_COUNTER_JSON)
                    }
                    req.method == "PATCH" && path == "/api/v1/counters/$COUNTER_ID" -> {
                        capturedPatchBodies += bodyStr
                        jsonResponse(
                            chain,
                            200,
                            SAMPLE_GOALS_COUNTER_JSON.replace("\"weeklyGoal\": 300", "\"weeklyGoal\": null")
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

        val summaries = repository.fetchCounters(
            dayStartMs = 1000L,
            weekStartMs = 900L,
            monthStartMs = 800L,
            yearStartMs = 700L
        )
        assertEquals("dayStartMs=1000&weekStartMs=900&monthStartMs=800&yearStartMs=700", capturedQuery)
        assertEquals(1, summaries.size)
        assertEquals(50, summaries[0].counter.dailyGoal)
        assertEquals(300, summaries[0].counter.weeklyGoal)
        assertNull(summaries[0].counter.monthlyGoal)
        assertEquals(10000, summaries[0].counter.yearlyGoal)
        assertEquals(10, summaries[0].addedToday)
        assertEquals(45, summaries[0].addedThisWeek)
        assertEquals(120, summaries[0].addedThisMonth)
        assertEquals(950, summaries[0].addedThisYear)

        val created = repository.addCounter(
            name = "Pushups",
            initialIncrement = 10,
            incrementStep = 5,
            dailyGoal = 50,
            weeklyGoal = 300,
            monthlyGoal = null,
            yearlyGoal = 10000
        )
        assertEquals(50, created.dailyGoal)
        assertTrue(capturedCreateBody.contains("\"dailyGoal\":50"))
        assertTrue(capturedCreateBody.contains("\"weeklyGoal\":300"))
        assertFalse(capturedCreateBody.contains("monthlyGoal"))
        assertTrue(capturedCreateBody.contains("\"yearlyGoal\":10000"))

        val updated = repository.updateCounter(
            counterId = COUNTER_ID,
            dailyGoal = PatchField.Set(60),
            weeklyGoal = PatchField.Set(null),
            monthlyGoal = PatchField.Unchanged,
            yearlyGoal = PatchField.Unchanged
        )
        assertNull(updated.weeklyGoal)
        assertTrue(capturedPatchBodies[0].contains("\"dailyGoal\":60"))
        assertTrue(capturedPatchBodies[0].contains("\"weeklyGoal\":null"))
        assertFalse(capturedPatchBodies[0].contains("monthlyGoal"))
        assertFalse(capturedPatchBodies[0].contains("yearlyGoal"))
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
                                  "incrementStep": 5,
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
        assertTrue(exportedJson.contains("\"incrementStep\": 5"))

        val importedSummary = repository.importLosslessJson(exportedJson)
        assertEquals(mapOf("Pushups" to 2), importedSummary)
        assertTrue(capturedImportBody.contains("1700000000123"))
        assertTrue(capturedImportBody.contains("1700000000456"))
        assertTrue(capturedImportBody.contains("\"incrementStep\":5"))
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
              "incrementStep": 5,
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
              "incrementStep": 5,
              "isExpanded": true,
              "sortOrder": 0,
              "createdAt": "2026-01-01T00:00:00.000Z",
              "updatedAt": "2026-01-01T00:00:00.000Z",
              "addedToday": 10,
              "latestLog": $SAMPLE_LOG_JSON
            }
        """.trimIndent()

        private val SAMPLE_GOALS_COUNTER_JSON = """
            {
              "id": "$COUNTER_ID",
              "userId": "u1111111-1111-4111-8111-111111111111",
              "name": "Pushups",
              "currentCount": 25,
              "lastIncrementAmount": 10,
              "incrementStep": 5,
              "dailyGoal": 50,
              "weeklyGoal": 300,
              "monthlyGoal": null,
              "yearlyGoal": 10000,
              "isExpanded": true,
              "sortOrder": 0,
              "createdAt": "2026-01-01T00:00:00.000Z",
              "updatedAt": "2026-01-01T00:00:00.000Z"
            }
        """.trimIndent()

        private val SAMPLE_GOALS_SUMMARY_JSON = """
            {
              "id": "$COUNTER_ID",
              "userId": "u1111111-1111-4111-8111-111111111111",
              "name": "Pushups",
              "currentCount": 25,
              "lastIncrementAmount": 10,
              "incrementStep": 5,
              "dailyGoal": 50,
              "weeklyGoal": 300,
              "monthlyGoal": null,
              "yearlyGoal": 10000,
              "isExpanded": true,
              "sortOrder": 0,
              "createdAt": "2026-01-01T00:00:00.000Z",
              "updatedAt": "2026-01-01T00:00:00.000Z",
              "addedToday": 10,
              "addedThisWeek": 45,
              "addedThisMonth": 120,
              "addedThisYear": 950,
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
