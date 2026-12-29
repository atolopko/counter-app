package com.example.counterapp.data.sync

import com.example.counterapp.auth.SignedInGoogleUser
import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.ServerConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PendingIncrement(
    val clientEventId: String,
    val scopeKey: String,
    val counterId: String,
    val amount: Int,
    val timestampMs: Long,
    val createdAtMs: Long,
    val retryCount: Int = 0,
    val lastError: String? = null
)

@Serializable
private data class PendingIncrementEnvelope(
    val version: Int = 1,
    val items: List<PendingIncrement> = emptyList()
)

fun buildSyncScopeKey(
    serverConfig: ServerConfig,
    signedInUser: SignedInGoogleUser?
): String {
    val authScope = when (serverConfig.authMode) {
        AndroidAuthMode.FIREBASE -> {
            val email = signedInUser?.email?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
            val identity = email ?: signedInUser?.uid?.trim()?.takeIf { it.isNotEmpty() } ?: "signed-out"
            "firebase:$identity"
        }

        AndroidAuthMode.DEV -> {
            val devEmail = serverConfig.devEmail.trim()
                .ifBlank { ServerConfig.DEFAULT_DEV_EMAIL }
                .lowercase()
            "dev:$devEmail"
        }
    }
    return "${serverConfig.normalizedBaseUrl}|$authScope"
}

fun resolveActiveSyncScopeKey(
    serverConfig: ServerConfig,
    signedInUser: SignedInGoogleUser?
): String? {
    if (serverConfig.authMode == AndroidAuthMode.FIREBASE && signedInUser == null) {
        return null
    }
    return buildSyncScopeKey(serverConfig, signedInUser)
}

interface PendingIncrementStore {
    fun loadAll(): List<PendingIncrement>
    fun saveAll(items: List<PendingIncrement>)
    fun awaitPendingWrites() {}
}

class InMemoryPendingIncrementStore(
    initialItems: List<PendingIncrement> = emptyList()
) : PendingIncrementStore {
    private val lock = Any()
    private var items: List<PendingIncrement> = initialItems.toList()

    override fun loadAll(): List<PendingIncrement> = synchronized(lock) { items.toList() }

    override fun saveAll(items: List<PendingIncrement>) {
        synchronized(lock) {
            this.items = items.toList()
        }
    }
}

class FilePendingIncrementStore(
    private val file: File,
    private val writeExecutor: ExecutorService? = null
) : PendingIncrementStore {
    private val lock = Any()
    private val futureLock = Any()
    private var lastWriteFuture: Future<*>? = null
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun loadAll(): List<PendingIncrement> {
        runCatching { awaitPendingWrites() }
        return synchronized(lock) {
            if (!file.exists() || file.length() == 0L) {
                return emptyList()
            }
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.trim()
                ?: return emptyList()
            if (raw.isEmpty()) return emptyList()

            runCatching {
                json.decodeFromString<PendingIncrementEnvelope>(raw).items
            }.getOrElse {
                runCatching { json.decodeFromString<List<PendingIncrement>>(raw) }
                    .getOrDefault(emptyList())
            }
        }
    }

    override fun saveAll(items: List<PendingIncrement>) {
        val snapshot = items.toList()
        val executor = writeExecutor
        if (executor == null) {
            synchronized(lock) {
                writeSnapshotLocked(snapshot)
            }
        } else {
            synchronized(futureLock) {
                lastWriteFuture = executor.submit {
                    synchronized(lock) {
                        writeSnapshotLocked(snapshot)
                    }
                }
            }
        }
    }

    override fun awaitPendingWrites() {
        val future = synchronized(futureLock) { lastWriteFuture } ?: return
        try {
            future.get()
        } catch (e: ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    private fun writeSnapshotLocked(items: List<PendingIncrement>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val payload = json.encodeToString(PendingIncrementEnvelope(version = 1, items = items))
        val tempFile = File(parent ?: File("."), "${file.name}.tmp")
        FileOutputStream(tempFile).use { fos ->
            fos.write(payload.toByteArray(Charsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        try {
            Files.move(
                tempFile.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                tempFile.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }
}
