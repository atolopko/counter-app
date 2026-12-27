package com.example.counterapp.data

import android.content.Context

enum class AndroidAuthMode {
    FIREBASE,
    DEV
}

data class ServerConfig(
    val baseUrl: String = CLOUD_PROD_URL,
    val authMode: AndroidAuthMode = AndroidAuthMode.FIREBASE,
    val devEmail: String = DEFAULT_DEV_EMAIL
) {
    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/')

    val isNonProd: Boolean
        get() = normalizedBaseUrl != CLOUD_PROD_URL || authMode != AndroidAuthMode.FIREBASE

    val environmentLabel: String
        get() = when (normalizedBaseUrl) {
            CLOUD_PROD_URL -> "Cloud Run PROD"
            CLOUD_DEV_URL -> "Cloud Run DEV"
            DEFAULT_LOCAL_URL, "http://127.0.0.1:8080", "http://localhost:8080" -> "Local"
            else -> normalizedBaseUrl
        }

    companion object {
        const val DEFAULT_LOCAL_URL = "http://10.0.2.2:8080"
        const val CLOUD_DEV_URL = "https://counter-app-api-dev-vvcbu74mca-ue.a.run.app"
        const val CLOUD_PROD_URL = "https://counter-app-api-prod-vvcbu74mca-ue.a.run.app"
        const val DEFAULT_DEV_EMAIL = "atolopko@gmail.com"
    }
}

interface ServerConfigStore {
    fun load(): ServerConfig
    fun save(config: ServerConfig)
}

class InMemoryServerConfigStore(
    initial: ServerConfig = ServerConfig()
) : ServerConfigStore {
    private var current: ServerConfig = initial

    override fun load(): ServerConfig = current

    override fun save(config: ServerConfig) {
        current = config
    }
}

class SharedPrefsServerConfigStore(
    context: Context
) : ServerConfigStore {
    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): ServerConfig {
        val baseUrl = prefs.getString(KEY_BASE_URL, ServerConfig.CLOUD_PROD_URL)
            ?.takeIf { it.isNotBlank() }
            ?: ServerConfig.CLOUD_PROD_URL
        val modeRaw = prefs.getString(KEY_AUTH_MODE, AndroidAuthMode.FIREBASE.name)
        val authMode = runCatching { AndroidAuthMode.valueOf(modeRaw.orEmpty()) }
            .getOrDefault(AndroidAuthMode.FIREBASE)
        val devEmail = prefs.getString(KEY_DEV_EMAIL, ServerConfig.DEFAULT_DEV_EMAIL)
            ?.takeIf { it.isNotBlank() }
            ?: ServerConfig.DEFAULT_DEV_EMAIL

        return ServerConfig(
            baseUrl = baseUrl,
            authMode = authMode,
            devEmail = devEmail
        )
    }

    override fun save(config: ServerConfig) {
        prefs.edit()
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_AUTH_MODE, config.authMode.name)
            .putString(KEY_DEV_EMAIL, config.devEmail.trim())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "counterapp_server_prefs"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_AUTH_MODE = "auth_mode"
        private const val KEY_DEV_EMAIL = "dev_email"
    }
}
