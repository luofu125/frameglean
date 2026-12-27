package com.luofu125.frameglean

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class TransferTest {
    private val data: ByteArray = ByteArray(6 * 1024 * 1024 + 123) { ((it * 31 + 17) % 251).toByte() }

    private fun parseRange(header: String?, total: Int): Triple<Int, Int, Boolean> {
        if (header == null || !header.startsWith("bytes=")) return Triple(0, total - 1, false)
        val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(header) ?: return Triple(0, total - 1, false)
        val s = m.groupValues[1].toInt()
        val e = if (m.groupValues[2].isEmpty()) total - 1 else m.groupValues[2].toInt()
        return Triple(s, minOf(e, total - 1), true)
    }

    private fun responseForRange(header: String?, total: Int): MockResponse {
        val (s, e, partial) = parseRange(header, total)
        val slice = data.copyOfRange(s, e + 1)
        return MockResponse()
            .setResponseCode(if (partial) 206 else 200)
            .setHeader("Content-Type", "application/octet-stream")
            .setHeader("ETag", "\"etag-fixed\"")
            .setHeader("Content-Range", "bytes $s-$e/$total")
            .setBody(okio.Buffer().write(slice))
    }

    @Test
    fun download_norm_and_chunk_formula() {
        val n = normalizeDownloadOpts(DownloadOpts(threads = 40, maxThreads = 99, chunkBytes = 10 * 1024, autoExpand = true))
        assertEquals(32, n.maxThreads)
        assertEquals(32, n.threads)
        assertEquals(0, n.chunkBytes) // <64KB 且非 0 归零

        val s = normDownloadSettings(3, 20, 32, false)
        assertEquals(3, s.maxThreads)
        assertEquals(3, s.startThreads)
        assertEquals(0, s.chunkKB)
        assertEquals(false, s.autoExpand)

        assertEquals(524288L, parallelChunkBytes(64L * 1024 * 1024, 512 * 1024, 16))
        // 64MB / (16*4) = 1MB
        assertEquals(1048576L, parallelChunkBytes(64L * 1024 * 1024, 0, 16))
        assertEquals(256 * 1024L, parallelChunkBytes(4L * 1024 * 1024, 0, 32))
    }

    @Test
    fun parallel_range_download_writes_exact_bytes_and_retries_failed_chunk() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val flakyTriggered = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val rh = request.getHeader("Range")
                    // 让 512KB–1MB 这一段第一次故意失败，验证 3 次重试与进度回滚不破坏文件内容
                    if (rh == "bytes=524288-1048575" && flakyTriggered.getAndIncrement() == 0) {
                        return MockResponse().setResponseCode(500).setBody("boom")
                    }
                    return responseForRange(rh, data.size)
                }
            }
            server.start()
            val dest = File(System.getProperty("java.io.tmpdir"), "fg-transfer-test-${System.nanoTime()}.bin")
            try {
                var lastP = 0f
                Transfer(opts = DownloadOpts(threads = 2, maxThreads = 8, chunkBytes = 512 * 1024, autoExpand = false))
                    .fetch(server.url("/video.mp4"), dest) { p -> lastP = p }
                assertTrue(dest.exists())
                assertEquals(data.size.toLong(), dest.length())
                assertArrayEquals(data, dest.readBytes())
                assertEquals(1f, lastP, 0.001f)
                assertTrue("flaky range should have been retried", flakyTriggered.get() >= 2)
            } finally {
                dest.delete()
            }
        }
    }

    @Test
    fun single_stream_fallback_without_range_support() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(200).setBody("html body? no").setHeader("Content-Type", "text/html")
            }
            server.start()
            val dest = File(System.getProperty("java.io.tmpdir"), "fg-single-test-${System.nanoTime()}.mp4")
            try {
                var threw = false
                try {
                    Transfer().fetch(server.url("/page"), dest) {}
                } catch (e: Problem) {
                    threw = true
                    assertEquals(R.string.bad_link, e.label)
                }
                assertTrue("text/html must not be saved as video", threw)
            } finally {
                dest.delete()
            }
        }
    }

    @Test
    fun single_stream_exact_bytes_no_range() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(200).setHeader("Content-Type", "video/mp4")
                        .setHeader("Accept-Ranges", "none")
                        .setBody(okio.Buffer().write(data))
            }
            server.start()
            val dest = File(System.getProperty("java.io.tmpdir"), "fg-single-bytes-${System.nanoTime()}.mp4")
            try {
                Transfer().fetch(server.url("/direct"), dest) {}
                assertArrayEquals(data, dest.readBytes())
            } finally {
                dest.delete()
            }
        }
    }

    @Test
    fun base64_unused_guard() {
        assertEquals(4, Base64.getEncoder().encodeToString(byteArrayOf(1)).length)
    }
}
