package com.luofu125.frameglean

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONArray

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsAndUpdateTest {
    @Test
    fun app_settings_key_stays_private_and_roundtrips() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val s = AppSettings.get(ctx)
        s.saveAi(AiConfig("https://api.deepseek.com/v1", "deepseek-flash", "sk-old123456"), typedKey = null, clearKey = true)
        assertEquals("", s.ai().apiKey)

        s.saveAi(AiConfig("https://api.deepseek.com/v1", "deepseek-flash", ""), typedKey = " sk-new\n999 ")
        assertEquals("sk-new999", s.ai().apiKey)
        assertEquals("sk-n••••w999", s.ai().keyHint)

        // 留空 typedKey = 保留旧 Key
        s.saveAi(AiConfig("https://open.bigmodel.cn/api/paas/v4", "glm-4.7-flash", ""), typedKey = "", clearKey = false)
        assertEquals("sk-new999", s.ai().apiKey)
        assertTrue(s.ai().configured)
        s.saveAi(s.ai(), clearKey = true)
        assertEquals("", s.ai().apiKey)
    }

    @Test
    fun preview_sync_policy_handles_buffer_pause_drift_and_catchup() {
                // 视频缓冲中 → 立即暂停音频
        val buf = PreviewSyncPolicy.evaluate(PreviewSyncPolicy.Inputs(1000, 1000, videoPlaying = true, videoBuffering = true, audioPlaying = true))
        assertTrue(buf.pauseAudio)

        // 音频未播且视频正常 → 恢复音频并对齐位置
        val resume = PreviewSyncPolicy.evaluate(PreviewSyncPolicy.Inputs(2000, 1200, videoPlaying = true, videoBuffering = false, audioPlaying = false))
        assertTrue(resume.startAudio)
        assertEquals(2000L, resume.seekAudioToMs)

        // 漂移 300ms → 调速而非 seek
        val speed = PreviewSyncPolicy.evaluate(PreviewSyncPolicy.Inputs(5000, 4700, videoPlaying = true, videoBuffering = false, audioPlaying = true, audioSpeed = 1.0f))
        assertNull(speed.seekAudioToMs)
        assertEquals(1.06f, speed.setAudioSpeed ?: 0f, 0.001f)

        // 漂移 900ms → seek 对齐并重置语速
        val seek = PreviewSyncPolicy.evaluate(PreviewSyncPolicy.Inputs(8000, 7100, videoPlaying = true, videoBuffering = false, audioPlaying = true, audioSpeed = 1.06f))
        assertEquals(8000L, seek.seekAudioToMs)
        assertEquals(1.0f, seek.setAudioSpeed ?: 0f, 0.001f)

        assertEquals(PreviewChannels.AUTO, PreviewChannels.norm("merge"))
        assertEquals(PreviewChannels.DUAL, PreviewChannels.norm("dual"))
        assertEquals(PreviewChannels.AUTO, PreviewChannels.norm("junk"))
    }

    @Test
    fun updates_pick_best_apk_release_and_parse_sums() {
        val json = JSONArray(
            """[
              {"tag_name":"v2.2.0","draft":false,"prerelease":false,"html_url":"https://gh/2.2.0","assets":[{"name":"FrameGlean-2.2.0-windows-amd64-setup.exe","browser_download_url":"https://gh/win.exe"}]},
              {"tag_name":"v2.3.0","draft":false,"prerelease":true,"html_url":"https://gh/2.3.0","assets":[{"name":"FrameGlean-2.3.0-android-arm64.apk","browser_download_url":"https://gh/a230.apk","size":100},{"name":"FrameGlean-2.3.0-SHA256SUMS","browser_download_url":"https://gh/sums230"}]},
              {"tag_name":"v2.4.0","draft":false,"prerelease":true,"html_url":"https://gh/2.4.0","assets":[{"name":"FrameGlean-2.4.0-android-arm64.apk","browser_download_url":"https://gh/a240.apk","size":200},{"name":"FrameGlean-2.4.0-SHA256SUMS","browser_download_url":"https://gh/sums240"}]},
              {"tag_name":"v9.9.9","draft":true,"prerelease":true,"assets":[{"name":"x-android-arm64.apk","browser_download_url":"https://gh/draft.apk"}]}
            ]"""
        )
        val best = Updates.pickBestApkRelease(json)!!
        assertEquals("2.4.0", best.version)
        assertEquals("https://gh/a240.apk", best.apkUrl)
        assertEquals("https://gh/sums240", best.sumsUrl)

        val sums = "be9749990133ce3ec40c2a3351f5b9366458efa95232a080919ac8c9cbbdc41d *FrameGlean-2.4.0-android-arm64.apk\n"
        assertEquals("be9749990133ce3ec40c2a3351f5b9366458efa95232a080919ac8c9cbbdc41d", Updates.parseSha256FromSums(sums, "FrameGlean-2.4.0-android-arm64.apk"))
        assertEquals("", Updates.parseSha256FromSums(sums, "other.apk"))
    }

    @Test
    fun download_and_verify_checks_sha256_and_rejects_tamper() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val apkBytes = ByteArray(4096) { (it % 127).toByte() }
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/sums" -> MockResponse().setBody("$sha *pkg.apk\n")
                    "/bad-sums" -> MockResponse().setBody("${"0".repeat(64)} *pkg.apk\n")
                    "/pkg.apk" -> MockResponse().setBody(okio.Buffer().write(apkBytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()
            val outDir = java.io.File(System.getProperty("java.io.tmpdir"), "fg-upd-test-${System.nanoTime()}")
            try {
                val rel = ApkRelease("v2.4.0", "2.4.0", server.url("/pkg.apk").toString(), "pkg.apk", apkBytes.size.toLong(), server.url("/sums").toString(), "https://gh/r")
                var lastP = 0f
                val f = Updates.downloadAndVerify(rel, outDir) { p -> lastP = p }
                assertTrue(f.exists() && f.length() == apkBytes.size.toLong())
                assertEquals(1f, lastP, 0.001f)

                val badRel = rel.copy(sumsUrl = server.url("/bad-sums").toString())
                try {
                    Updates.downloadAndVerify(badRel, outDir)
                    fail("tampered SHA256 must fail")
                } catch (e: java.io.IOException) {
                    assertTrue(e.message.orEmpty().contains("SHA-256"))
                }
                // 失败后 .part 残留文件应被清理
                assertFalse(java.io.File(outDir, "pkg.apk.part").exists())
            } finally {
                outDir.deleteRecursively()
            }
        }
    }

    @Test
    fun webview_driver_pure_helpers_unwrap_and_snapshot() {
        assertEquals("""{"url":"https://a.com"}""", WebViewPageDriver.unwrapJsResult("\"{\\\"url\\\":\\\"https://a.com\\\"}\""))
        assertEquals("OK", WebViewPageDriver.unwrapJsResult("\"OK\""))
        assertEquals("", WebViewPageDriver.unwrapJsResult("null"))

        val snap = WebViewPageDriver.parseSnapshotJson("""{"url":"https://a.com","title":"T","text":"body","elements":[{"ref":0,"tag":"BUTTON","type":"submit","text":"Go"}]}""")
        assertEquals("https://a.com", snap.url)
        assertEquals(1, snap.elements.size)
        assertEquals("button", snap.elements[0].tag)
        assertEquals(0, snap.elements[0].ref)
    }
}
