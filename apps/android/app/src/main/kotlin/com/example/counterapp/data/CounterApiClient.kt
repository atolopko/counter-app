package com.example.counterapp.data

import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class ApiClientException(
    val statusCode: Int,
    val errorCode: String,
    override val message: String
) : Exception(message)

@OptIn(ExperimentalSerializationApi::class)
class CounterApiClient(
    private val configProvider: () -> ServerConfig,
    private val idTokenProvider: suspend (forceRefresh: Boolean) -> String? = { null },
    private val http: OkHttpClient = defaultHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private data class RawHttpResponse(
        val code: Int,
        val isSuccessful: Boolean,
        val body: String
    )

    private fun executeRaw(
        method: String,
        url: String,
        authHeaderName: String?,
        authHeaderValue: String?,
        bodyJson: String?,
        idempotencyKey: String?
    ): RawHttpResponse {
        val builder = Request.Builder().url(url)
        if (!authHeaderName.isNullOrBlank() && !authHeaderValue.isNullOrBlank()) {
            builder.header(authHeaderName, authHeaderValue)
        }
        if (!idempotencyKey.isNullOrBlank()) {
            builder.header("Idempotency-Key", idempotencyKey)
        }

        val reqBody = bodyJson?.toRequestBody(jsonMediaType)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(reqBody ?: "{}".toRequestBody(jsonMediaType))
            "PUT" -> builder.put(reqBody ?: "{}".toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch(reqBody ?: "{}".toRequestBody(jsonMediaType))
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody)
        }

        return http.newCall(builder.build()).execute().use { resp ->
            RawHttpResponse(
                code = resp.code,
                isSuccessful = resp.isSuccessful,
                body = resp.body?.string().orEmpty()
            )
        }
    }

    private suspend inline fun <reified T> execute(
        method: String,
        path: String,
        bodyJson: String? = null,
        idempotencyKey: String? = null
    ): T = withContext(ioDispatcher) {
        val cfg = configProvider()
        val url = "${cfg.normalizedBaseUrl}$path"

        val resp = when (cfg.authMode) {
            AndroidAuthMode.FIREBASE -> {
                val initialToken = idTokenProvider(false)?.trim()
                if (initialToken.isNullOrEmpty()) {
                    throw ApiClientException(
                        statusCode = 401,
                        errorCode = "NOT_SIGNED_IN",
                        message = "Sign in with Google to access ${cfg.environmentLabel}."
                    )
                }
                val firstAttempt = executeRaw(
                    method = method,
                    url = url,
                    authHeaderName = "Authorization",
                    authHeaderValue = "Bearer $initialToken",
                    bodyJson = bodyJson,
                    idempotencyKey = idempotencyKey
                )
                if (firstAttempt.code == 401) {
                    val refreshedToken = runCatching { idTokenProvider(true)?.trim() }.getOrNull()
                    if (!refreshedToken.isNullOrEmpty() && refreshedToken != initialToken) {
                        executeRaw(
                            method = method,
                            url = url,
                            authHeaderName = "Authorization",
                            authHeaderValue = "Bearer $refreshedToken",
                            bodyJson = bodyJson,
                            idempotencyKey = idempotencyKey
                        )
                    } else {
                        firstAttempt
                    }
                } else {
                    firstAttempt
                }
            }

            AndroidAuthMode.DEV -> {
                val devEmail = cfg.devEmail.trim()
                executeRaw(
                    method = method,
                    url = url,
                    authHeaderName = if (devEmail.isNotEmpty()) "X-Dev-User-Email" else null,
                    authHeaderValue = devEmail.ifEmpty { null },
                    bodyJson = bodyJson,
                    idempotencyKey = idempotencyKey
                )
            }
        }

        if (!resp.isSuccessful) {
            val parsed = runCatching { json.decodeFromString<ApiErrorEnvelope>(resp.body) }.getOrNull()
            throw ApiClientException(
                statusCode = resp.code,
                errorCode = parsed?.error?.code ?: "HTTP_${resp.code}",
                message = parsed?.error?.message ?: "Request failed (HTTP ${resp.code})"
            )
        }

        if (T::class == Unit::class) {
            @Suppress("UNCHECKED_CAST")
            Unit as T
        } else {
            json.decodeFromString<T>(resp.body)
        }
    }

    // =========================================================================
    // Users & Auth
    // =========================================================================

    suspend fun getMe(): MeResponseDto = execute("GET", "/api/v1/me")

    // =========================================================================
    // Counters & Event Logs
    // =========================================================================

    suspend fun listCounters(
        dayStartMs: Long? = null,
        weekStartMs: Long? = null,
        monthStartMs: Long? = null,
        yearStartMs: Long? = null
    ): List<CounterSummaryDto> {
        val query = buildPeriodQuery(dayStartMs, weekStartMs, monthStartMs, yearStartMs)
        return execute<CountersListResponseDto>("GET", "/api/v1/counters$query").counters
    }

    suspend fun createCounter(request: CreateCounterRequestDto): CounterDto =
        execute("POST", "/api/v1/counters", json.encodeToString(request))

    suspend fun getCounter(
        id: String,
        dayStartMs: Long? = null,
        weekStartMs: Long? = null,
        monthStartMs: Long? = null,
        yearStartMs: Long? = null
    ): CounterSummaryDto {
        val query = buildPeriodQuery(dayStartMs, weekStartMs, monthStartMs, yearStartMs)
        return execute("GET", "/api/v1/counters/$id$query")
    }

    suspend fun updateCounter(id: String, request: UpdateCounterRequestDto): CounterDto =
        execute("PATCH", "/api/v1/counters/$id", serializeUpdateCounterRequest(request))

    private fun buildPeriodQuery(
        dayStartMs: Long?,
        weekStartMs: Long?,
        monthStartMs: Long?,
        yearStartMs: Long?
    ): String {
        val params = buildList {
            dayStartMs?.let { add("dayStartMs=$it") }
            weekStartMs?.let { add("weekStartMs=$it") }
            monthStartMs?.let { add("monthStartMs=$it") }
            yearStartMs?.let { add("yearStartMs=$it") }
        }
        return if (params.isEmpty()) "" else "?${params.joinToString("&")}"
    }

    internal fun serializeUpdateCounterRequest(request: UpdateCounterRequestDto): String {
        val obj = buildJsonObject {
            request.name?.let { put("name", JsonPrimitive(it)) }
            request.lastIncrementAmount?.let { put("lastIncrementAmount", JsonPrimitive(it)) }
            request.incrementStep?.let { put("incrementStep", JsonPrimitive(it)) }
            request.isExpanded?.let { put("isExpanded", JsonPrimitive(it)) }
            request.sortOrder?.let { put("sortOrder", JsonPrimitive(it)) }
            when (val field = request.dailyGoal) {
                is PatchField.Set -> put("dailyGoal", field.value?.let(::JsonPrimitive) ?: JsonNull)
                PatchField.Unchanged -> Unit
            }
            when (val field = request.weeklyGoal) {
                is PatchField.Set -> put("weeklyGoal", field.value?.let(::JsonPrimitive) ?: JsonNull)
                PatchField.Unchanged -> Unit
            }
            when (val field = request.monthlyGoal) {
                is PatchField.Set -> put("monthlyGoal", field.value?.let(::JsonPrimitive) ?: JsonNull)
                PatchField.Unchanged -> Unit
            }
            when (val field = request.yearlyGoal) {
                is PatchField.Set -> put("yearlyGoal", field.value?.let(::JsonPrimitive) ?: JsonNull)
                PatchField.Unchanged -> Unit
            }
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    suspend fun deleteCounter(id: String) {
        execute<Unit>("DELETE", "/api/v1/counters/$id")
    }

    suspend fun incrementCounter(
        id: String,
        amount: Int,
        timestampMs: Long? = null,
        idempotencyKey: String = UUID.randomUUID().toString()
    ): IncrementCounterResponseDto {
        val payload = IncrementCounterRequestDto(
            amount = amount,
            timestampMs = timestampMs,
            idempotencyKey = idempotencyKey
        )
        return execute(
            method = "POST",
            path = "/api/v1/counters/$id/increment",
            bodyJson = json.encodeToString(payload),
            idempotencyKey = idempotencyKey
        )
    }

    suspend fun undoCounter(id: String): UndoCounterResponseDto =
        execute("POST", "/api/v1/counters/$id/undo")

    suspend fun listCounterLogs(id: String): List<EventLogDto> =
        execute<EventLogsListResponseDto>("GET", "/api/v1/counters/$id/logs").logs

    suspend fun updateCounterLog(
        counterId: String,
        logId: String,
        request: UpdateEventLogRequestDto
    ): UpdateEventLogResponseDto =
        execute("PATCH", "/api/v1/counters/$counterId/logs/$logId", json.encodeToString(request))

    suspend fun deleteCounterLog(counterId: String, logId: String): DeleteEventLogResponseDto =
        execute("DELETE", "/api/v1/counters/$counterId/logs/$logId")

    // =========================================================================
    // Lossless JSON Import / Export
    // =========================================================================

    suspend fun exportJson(): LosslessExportPayloadDto =
        execute("GET", "/api/v1/export/json")

    suspend fun importJson(payload: LosslessExportPayloadDto): JsonImportResponseDto =
        execute("POST", "/api/v1/import/json", json.encodeToString(payload))

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
