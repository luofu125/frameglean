package com.luofu125.frameglean

import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.min

fun directLink(text: String): HttpUrl {
    val url = Regex("https://[^\\s<>\"，。！？、]+", RegexOption.IGNORE_CASE).find(text)?.value
        ?.trimEnd('.', ',', ')', '）', '】', ';')?.toHttpUrlOrNull()
    if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) throw Problem(R.string.bad_link)
    return url
}

data class DownloadOpts(
    val threads: Int = 6,
    val maxThreads: Int = 16,
    val chunkBytes: Int = 0,
    val autoExpand: Boolean = true,
)

/** 桌面 normDownload 同款夹取（1–32 线程、起始不超过上限、手动分片 ≥64KB 否则自动、8MB 封顶）。 */
fun normalizeDownloadOpts(opts: DownloadOpts): DownloadOpts {
    val mx = opts.maxThreads.coerceIn(1, 32)
    val st = (if (opts.threads <= 0) 6 else opts.threads).coerceIn(1, mx)
    val ck = opts.chunkBytes.coerceIn(0, 8 * 1024 * 1024)
    val validCk = if (ck == 0 || ck >= 64 * 1024) ck else 0
    return DownloadOpts(st, mx, validCk, opts.autoExpand)
}

/** 桌面 downloader.js 分片公式：手动 ≥64KB 用用户值，否则按「最大线程×4 块」反推并夹取 256KB–4MB。 */
fun parallelChunkBytes(size: Long, manualChunkBytes: Int, maxThreads: Int): Long {
    val norm = normalizeDownloadOpts(DownloadOpts(threads = 6, maxThreads = maxThreads, chunkBytes = manualChunkBytes))
    return if (norm.chunkBytes >= 64 * 1024) {
        norm.chunkBytes.toLong()
    } else {
        ceil(size.toDouble() / (norm.maxThreads * 4.0)).toLong().coerceIn(256L * 1024, 4L * 1024 * 1024)
    }
}

/** The caller owns a fresh cache file. Never append or publish a partial response. */
class Transfer(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build(),
    private val headers: Map<String, String> = emptyMap(),
    private val opts: DownloadOpts = DownloadOpts(),
) {
    private val activeCalls = ConcurrentLinkedQueue<okhttp3.Call>()

    private fun request(url: HttpUrl, range: String? = null, tag: String? = null): Response {
        val req = Request.Builder().url(url).header("Accept-Encoding", "identity")
        if (range != null) req.header("Range", "bytes=$range")
        if (tag != null) req.header("If-Range", tag)
        for ((k, v) in headers) req.header(k, v)
        val call = client.newCall(req.build())
        activeCalls.add(call)
        try {
            val resp = call.execute()
            // 响应体消费结束后从活动列表移除（响应 close 时请求已完成，这里保守在用完即关由调用处 use{} 处理）
            return resp
        } catch (e: Exception) {
            activeCalls.remove(call)
            throw e
        }
    }

    fun cancel() {
        runCatching { activeCalls.forEach { it.cancel() } }
        activeCalls.clear()
    }

    suspend fun fetch(url: HttpUrl, dest: File, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        val handle = job?.invokeOnCompletion { cause -> if (cause is CancellationException) cancel() }
        dest.parentFile?.mkdirs()
        try {
            val partial = try {
                request(url, "0-0").use { r ->
                    val size = r.header("Content-Range")?.let { Regex("bytes 0-0/(\\d+)").matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() }
                    val tag = r.header("ETag")?.takeIf { it.startsWith('"') } ?: r.header("Last-Modified")
                    if (r.code == 206 && size != null && size >= 3L * 1024 * 1024) size to (tag ?: "") else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { null }

            if (partial != null && (partial.second.isNotEmpty() || opts.autoExpand)) {
                try {
                    parallel(url, partial.first, partial.second, dest, progress)
                    return@withContext
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    coroutineContext.ensureActive()
                    progress(0f)
                } // 源站忽略 If-Range 或节点不支持：干净地退回单连接重下
            }
            single(url, dest, progress)
        } finally {
            handle?.dispose()
            activeCalls.clear()
        }
    }

    private suspend fun single(url: HttpUrl, dest: File, progress: (Float) -> Unit) {
        val r = request(url)
        try {
            val body = r.body ?: throw IOException("empty body")
            if (r.code != 200 || body.contentType()?.type == "text") throw Problem(R.string.bad_link)
            val size = body.contentLength()
            val parent = dest.parentFile ?: File(".")
            val room = parent.usableSpace - 32L * 1024 * 1024
            if (size > 0 && size > room) throw Problem(R.string.space)
            val buf = ByteArray(65536)
            var total = 0L
            dest.outputStream().use { out ->
                val input = body.byteStream()
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n == -1) break
                    total += n
                    if (room > 0 && total > room) throw Problem(R.string.space)
                    out.write(buf, 0, n)
                    if (size > 0) progress((total.toFloat() / size).coerceIn(0f, 1f))
                }
            }
            if (total == 0L || (size >= 0 && total != size)) throw IOException("incomplete download ($total/$size)")
        } finally {
            r.close()
        }
    }

    /**
     * 预切块 + 原子游标 worker 抢块（与桌面 downloader.js 同构）：
     * 共享一个 FileChannel 按绝对位置写（无 seek 竞争）；失败重试 3 次并回退本段已计进度；
     * 慢速自动扩容：每 2s 评估，平均速度 < 1.5MB/s 且未达 maxThreads 时追加 min(6, maxThreads-workers) 个 worker。
     */
    private suspend fun parallel(url: HttpUrl, size: Long, tag: String, dest: File, progress: (Float) -> Unit): Unit = coroutineScope {
        val norm = normalizeDownloadOpts(opts)
        val parent = dest.parentFile ?: File(".")
        if (size > parent.usableSpace - 32L * 1024 * 1024) throw Problem(R.string.space)

        val chunk = parallelChunkBytes(size, norm.chunkBytes, norm.maxThreads)
        val ranges = ArrayList<Pair<Long, Long>>()
        var p = 0L
        while (p < size) {
            ranges.add(p to minOf(size - 1, p + chunk - 1))
            p += chunk
        }

        val cursor = AtomicInteger(0)
        val done = AtomicLong(0L)
        val running = AtomicInteger(0)
        val lastEmit = AtomicLong(0L)

        RandomAccessFile(dest, "rw").use { raf ->
            raf.setLength(size)
            val channel = raf.channel

            suspend fun pullChunk(start: Long, end: Long) {
                var attempt = 1
                while (true) {
                    coroutineContext.ensureActive()
                    var localBytes = 0L
                    try {
                        val r = request(url, "$start-$end", tag.ifEmpty { null })
                        try {
                            if (r.code != 206) throw IOException("HTTP ${r.code} for range")
                            val cr = r.header("Content-Range").orEmpty()
                            if (cr.isNotEmpty() && !cr.startsWith("bytes $start-$end/")) throw IOException("range mismatch $cr")
                            val body = r.body ?: throw IOException("no body")
                            val buf = ByteArray(65536)
                            val bb = ByteBuffer.wrap(buf)
                            var filePos = start
                            body.byteStream().use { ins ->
                                while (localBytes < end - start + 1) {
                                    coroutineContext.ensureActive()
                                    val want = minOf(buf.size.toLong(), end - start + 1 - localBytes).toInt()
                                    val n = ins.read(buf, 0, want)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    bb.clear()
                                    bb.put(buf, 0, n)
                                    bb.flip()
                                    while (bb.hasRemaining()) {
                                        val w = channel.write(bb, filePos)
                                        if (w <= 0) throw IOException("file channel short write")
                                        filePos += w
                                    }
                                    localBytes += n
                                    done.addAndGet(n.toLong())
                                    val now = System.currentTimeMillis()
                                    val prev = lastEmit.get()
                                    if (now - prev >= 150 && lastEmit.compareAndSet(prev, now)) {
                                        progress((done.get().toFloat() / size).coerceIn(0f, 1f))
                                    }
                                }
                            }
                            if (localBytes != end - start + 1) throw IOException("short range $localBytes/${end - start + 1}")
                        } finally {
                            r.close()
                        }
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        if (localBytes > 0) done.addAndGet(-localBytes)
                        if (attempt >= 3 || coroutineContext[Job]?.isActive != true) throw e
                        attempt++
                        delay(300L * attempt)
                    }
                }
            }

            suspend fun worker() {
                running.incrementAndGet()
                try {
                    while (true) {
                        coroutineContext.ensureActive()
                        val idx = cursor.getAndIncrement()
                        if (idx >= ranges.size) break
                        val (s, e) = ranges[idx]
                        pullChunk(s, e)
                    }
                } finally {
                    running.decrementAndGet()
                }
            }

            val watcher = launch {
                val slowBytes = 1.5 * 1024 * 1024
                var startedAt = System.currentTimeMillis()
                var bootBytes = done.get()
                var spawnedTotal = norm.threads
                while (isActive) {
                    delay(2000)
                    if (cursor.get() >= ranges.size && running.get() == 0) break
                    if (!norm.autoExpand || cursor.get() >= ranges.size) continue
                    val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000.0).coerceAtLeast(0.5)
                    val avg = (done.get() - bootBytes) / elapsedSec
                    if (avg < slowBytes && spawnedTotal < norm.maxThreads) {
                        val extra = min(6, norm.maxThreads - spawnedTotal)
                        if (extra > 0) {
                            val scope = this@coroutineScope
                            spawnedTotal += extra
                            repeat(extra) { scope.launch { worker() } }
                            startedAt = System.currentTimeMillis()
                            bootBytes = done.get()
                        }
                    }
                }
            }

            val initial = List(norm.threads) { launch { worker() } }
            // 等所有 worker（含 watcher 后续追加的）收尾：轮询 running 与 cursor 并等待 initial jobs
            initial.joinAll()
            while (running.get() > 0 || cursor.get() < ranges.size) {
                coroutineContext.ensureActive()
                // 若某个追加 worker 抛异常，coroutineScope 会自动取消这里并向上传播失败
                delay(50)
                if (running.get() == 0 && cursor.get() < ranges.size) {
                    // 兜底拉起，确保不会因扩容 worker 退出而卡死
                    launch { worker() }.join()
                }
            }
            watcher.cancelAndJoin()
            if (done.get() != size) throw IOException("parallel size mismatch ${done.get()}/$size")
            progress(1f)
        }
    }
}
