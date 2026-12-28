package com.example.counterapp

import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.InMemoryServerConfigStore
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.util.AppVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigTest {

    @Test
    fun defaultConfigTargetsCloudProdWithFirebaseAuth() {
        val cfg = ServerConfig()
        assertEquals(ServerConfig.CLOUD_PROD_URL, cfg.baseUrl)
        assertEquals(AndroidAuthMode.FIREBASE, cfg.authMode)
        assertEquals(ServerConfig.DEFAULT_DEV_EMAIL, cfg.devEmail)
        assertFalse(cfg.isNonProd)
        assertEquals("Cloud Run PROD", cfg.environmentLabel)
    }

    @Test
    fun prodUrlWithTrailingSlashIsStillProd() {
        val cfg = ServerConfig(
            baseUrl = "${ServerConfig.CLOUD_PROD_URL}/",
            authMode = AndroidAuthMode.FIREBASE
        )
        assertFalse(cfg.isNonProd)
        assertEquals("Cloud Run PROD", cfg.environmentLabel)
    }

    @Test
    fun cloudDevConfigIsMarkedNonProd() {
        val cfg = ServerConfig(
            baseUrl = ServerConfig.CLOUD_DEV_URL,
            authMode = AndroidAuthMode.FIREBASE
        )
        assertTrue(cfg.isNonProd)
        assertEquals("Cloud Run DEV", cfg.environmentLabel)
    }

    @Test
    fun localDevConfigIsMarkedNonProd() {
        val cfg = ServerConfig(
            baseUrl = ServerConfig.DEFAULT_LOCAL_URL,
            authMode = AndroidAuthMode.DEV,
            devEmail = "dev@example.com"
        )
        assertTrue(cfg.isNonProd)
        assertEquals("Local", cfg.environmentLabel)
    }

    @Test
    fun prodUrlWithDevAuthModeIsMarkedNonProd() {
        val cfg = ServerConfig(
            baseUrl = ServerConfig.CLOUD_PROD_URL,
            authMode = AndroidAuthMode.DEV
        )
        assertTrue(cfg.isNonProd)
    }

    @Test
    fun customUrlUsesNormalizedUrlAsEnvironmentLabel() {
        val cfg = ServerConfig(
            baseUrl = "http://192.168.1.42:8080/",
            authMode = AndroidAuthMode.DEV
        )
        assertTrue(cfg.isNonProd)
        assertEquals("http://192.168.1.42:8080", cfg.environmentLabel)
    }

    @Test
    fun inMemoryServerConfigStorePersistsUpdates() {
        val store = InMemoryServerConfigStore()
        assertEquals(ServerConfig(), store.load())

        val localCfg = ServerConfig(
            baseUrl = ServerConfig.DEFAULT_LOCAL_URL,
            authMode = AndroidAuthMode.DEV,
            devEmail = "tester@example.com"
        )
        store.save(localCfg)
        assertEquals(localCfg, store.load())
    }

    @Test
    fun appVersionFormatHandlesMainFeatureDetachedAndBlank() {
        assertEquals("abcdef12", AppVersion.format("abcdef1234567890", "main"))
        assertEquals("dev@abcdef12", AppVersion.format("abcdef1234567890", "dev"))
        assertEquals(
            "feat/issue-5@abcdef12",
            AppVersion.format("abcdef12", "feat/issue-5")
        )
        assertEquals("abcdef12", AppVersion.format("abcdef1234567890", "HEAD"))
        assertEquals("abcdef12", AppVersion.format("abcdef1234567890", null))
        assertEquals("unknown", AppVersion.format("", "main"))
        assertEquals("unknown", AppVersion.format(null, "dev"))
    }
}
