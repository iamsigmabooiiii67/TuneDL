package com.sigma.tunedl

import com.sigma.tunedl.core.AppUpdateParser
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    private fun sampleRelease(): String {
        val assets = JSONArray()
        for (name in listOf("app-arm64-v8a-release.apk", "app-x86_64-release.apk", "app-universal-release.apk")) {
            assets.put(
                JSONObject()
                    .put("name", name)
                    .put("browser_download_url", "https://example.com/$name")
                    .put("size", 12345)
            )
        }
        val root = JSONObject()
            .put("tag_name", "latest")
            .put("name", "Latest build (build 42)")
            .put("body", "Automated rolling build.\nversionCode: 42\n")
            .put("published_at", "2026-12-10T21:00:00Z")
            .put("assets", assets)
        return root.toString()
    }

    @Test
    fun picksArm64AssetAndVersionCode() {
        val info = AppUpdateParser.parseRelease(sampleRelease(), listOf("arm64-v8a", "x86_64"))
        assertNotNull(info)
        info!!
        assertEquals("app-arm64-v8a-release.apk", info.apkName)
        assertEquals(42, info.versionCode)
        assertTrue(info.publishedAtMs > 0)
    }

    @Test
    fun fallsBackToUniversal() {
        val info = AppUpdateParser.parseRelease(sampleRelease(), listOf("mips"))
        assertEquals("app-universal-release.apk", info!!.apkName)
    }

    @Test
    fun newerComparesVersionCodeThenDate() {
        val info = AppUpdateParser.parseRelease(sampleRelease(), listOf("arm64-v8a"))!!
        assertTrue(AppUpdateParser.isNewer(info, installedVersionCode = 41, lastUpdateTimeMs = 0))
        assertFalse(AppUpdateParser.isNewer(info, installedVersionCode = 42, lastUpdateTimeMs = 0))
        assertFalse(AppUpdateParser.isNewer(info, installedVersionCode = 99, lastUpdateTimeMs = 0))
    }
}
