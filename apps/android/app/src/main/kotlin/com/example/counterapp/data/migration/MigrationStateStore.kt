package com.example.counterapp.data.migration

import android.content.Context
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class StoredMigrationReceipt(
    val clientMigrationId: String,
    val migratedAtMs: Long,
    val countersImported: Int,
    val eventsImported: Int
)

interface MigrationStateStore {
    fun getOrCreateMigrationId(envUrl: String, userIdentity: String): String
    fun isMigrated(envUrl: String, userIdentity: String): Boolean
    fun markMigrated(
        envUrl: String,
        userIdentity: String,
        countersImported: Int,
        eventsImported: Int,
        migratedAtMs: Long = System.currentTimeMillis()
    )
    fun getMigrationReceipt(envUrl: String, userIdentity: String): StoredMigrationReceipt?
}

internal fun migrationScopeKey(envUrl: String, userIdentity: String): String {
    val normalizedEnv = envUrl.trim().trimEnd('/').lowercase(Locale.US)
    val normalizedUser = userIdentity.trim().lowercase(Locale.US)
    val raw = "$normalizedEnv|$normalizedUser"
    val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

class InMemoryMigrationStateStore(
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) : MigrationStateStore {
    private val migrationIds = mutableMapOf<String, String>()
    private val receipts = mutableMapOf<String, StoredMigrationReceipt>()

    override fun getOrCreateMigrationId(envUrl: String, userIdentity: String): String {
        val key = migrationScopeKey(envUrl, userIdentity)
        return migrationIds.getOrPut(key) { idGenerator() }
    }

    override fun isMigrated(envUrl: String, userIdentity: String): Boolean {
        val key = migrationScopeKey(envUrl, userIdentity)
        return receipts.containsKey(key)
    }

    override fun markMigrated(
        envUrl: String,
        userIdentity: String,
        countersImported: Int,
        eventsImported: Int,
        migratedAtMs: Long
    ) {
        val key = migrationScopeKey(envUrl, userIdentity)
        val migrationId = migrationIds.getOrPut(key) { idGenerator() }
        receipts[key] = StoredMigrationReceipt(
            clientMigrationId = migrationId,
            migratedAtMs = migratedAtMs,
            countersImported = countersImported,
            eventsImported = eventsImported
        )
    }

    override fun getMigrationReceipt(envUrl: String, userIdentity: String): StoredMigrationReceipt? {
        val key = migrationScopeKey(envUrl, userIdentity)
        return receipts[key]
    }
}

class SharedPrefsMigrationStateStore(
    context: Context,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) : MigrationStateStore {
    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getOrCreateMigrationId(envUrl: String, userIdentity: String): String {
        val scope = migrationScopeKey(envUrl, userIdentity)
        val idKey = keyMigrationId(scope)
        val existing = prefs.getString(idKey, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing

        val created = idGenerator()
        prefs.edit().putString(idKey, created).apply()
        return created
    }

    override fun isMigrated(envUrl: String, userIdentity: String): Boolean {
        val scope = migrationScopeKey(envUrl, userIdentity)
        return prefs.getBoolean(keyMigrated(scope), false)
    }

    override fun markMigrated(
        envUrl: String,
        userIdentity: String,
        countersImported: Int,
        eventsImported: Int,
        migratedAtMs: Long
    ) {
        val scope = migrationScopeKey(envUrl, userIdentity)
        val migrationId = getOrCreateMigrationId(envUrl, userIdentity)
        prefs.edit()
            .putString(keyMigrationId(scope), migrationId)
            .putBoolean(keyMigrated(scope), true)
            .putLong(keyMigratedAt(scope), migratedAtMs)
            .putInt(keyCountersImported(scope), countersImported)
            .putInt(keyEventsImported(scope), eventsImported)
            .apply()
    }

    override fun getMigrationReceipt(envUrl: String, userIdentity: String): StoredMigrationReceipt? {
        val scope = migrationScopeKey(envUrl, userIdentity)
        if (!prefs.getBoolean(keyMigrated(scope), false)) return null
        val migrationId = prefs.getString(keyMigrationId(scope), null)?.takeIf { it.isNotBlank() }
            ?: return null
        return StoredMigrationReceipt(
            clientMigrationId = migrationId,
            migratedAtMs = prefs.getLong(keyMigratedAt(scope), 0L),
            countersImported = prefs.getInt(keyCountersImported(scope), 0),
            eventsImported = prefs.getInt(keyEventsImported(scope), 0)
        )
    }

    companion object {
        private const val PREFS_NAME = "counterapp_migration_prefs"
        private fun keyMigrationId(scope: String) = "migration_id_$scope"
        private fun keyMigrated(scope: String) = "migrated_$scope"
        private fun keyMigratedAt(scope: String) = "migrated_at_$scope"
        private fun keyCountersImported(scope: String) = "counters_imported_$scope"
        private fun keyEventsImported(scope: String) = "events_imported_$scope"
    }
}
