package com.luofu125.frameglean

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ApkRelease(
    val tag: String,
    val version: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val sumsUrl: String,
    val pageUrl: String,
)

/**
 * 应用内检查与下载 APK 更新（Android 8+ PackageInstaller 安装意图 + FileProvider + SHA256SUMS 校验）。
 * 注意：GitHub releases/latest 只返回正式版，而 Android 版本按规则以 prerelease 发布，
 * 所以这里查询 /releases 列表并挑选带 android arm64 APK 资产的最新版本，绝不误拿只有 Windows 包的版本。
 */
object Updates {
    private const val REPO = "luofu125/frameglean"

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun latestTag(): String {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "FrameGlean-Android")
            .build()
        client().newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return JSONObject(r.body?.string().orEmpty()).optString("tag_name").removePrefix("v")
        }
    }

    fun isNewer(latest: String, current: String): Boolean {
        fun parts(s: String) = s.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 纯函数：从 GitHub releases JSON 数组里挑出带 arm64 Android APK 的最高版本（忽略 draft，允许 prerelease）。 */
    fun pickBestApkRelease(arr: JSONArray): ApkRelease? {
        val candidates = ArrayList<ApkRelease>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            if (r.optBoolean("draft", false)) continue
            val tag = r.optString("tag_name").trim()
            if (tag.isBlank()) continue
            val assets = r.optJSONArray("assets") ?: continue
            var apkUrl = ""; var apkName = ""; var apkSize = 0L; var sumsUrl = ""
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                val name = a.optString("name")
                val url = a.optString("browser_download_url")
                if (url.isBlank()) continue
                if (name.endsWith(".apk", true)) {
                    if (apkUrl.isEmpty() || name.contains("arm64", true)) {
                        apkUrl = url; apkName = name; apkSize = a.optLong("size", 0L)
                    }
                } else if (name.endsWith("-SHA256SUMS", true) || name.equals("SHA256SUMS", true)) {
                    sumsUrl = url
                }
            }
            if (apkUrl.isNotBlank()) {
                candidates.add(ApkRelease(tag, tag.removePrefix("v"), apkUrl, apkName, apkSize, sumsUrl, r.optString("html_url")))
            }
        }
        candidates.sortWith { x, y ->
            val vx = x.version.split('.').map { it.toIntOrNull() ?: 0 }
            val vy = y.version.split('.').map { it.toIntOrNull() ?: 0 }
            for (k in 0 until 3) {
                val cmp = vy.getOrElse(k) { 0 }.compareTo(vx.getOrElse(k) { 0 })
                if (cmp != 0) return@sortWith cmp
            }
            0
        }
        return candidates.firstOrNull()
    }

    suspend fun findAndroidRelease(http: OkHttpClient? = null): ApkRelease? = withContext(Dispatchers.IO) {
        val c = http ?: client()
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases?per_page=20")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "FrameGlean-Android")
            .build()
        c.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub HTTP ${r.code}")
            pickBestApkRelease(JSONArray(r.body?.string().orEmpty()))
        }
    }

    fun parseSha256FromSums(text: String, apkName: String): String {
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.endsWith("*$apkName") || t.endsWith(" $apkName") || t.endsWith(apkName)) {
                val m = Regex("(?i)^([0-9a-f]{64})\\b").find(t)
                if (m != null) return m.groupValues[1].lowercase()
            }
        }
        return ""
    }

    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun downloadAndVerify(
        rel: ApkRelease,
        destDir: File,
        http: OkHttpClient? = null,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val c = http ?: client()
        destDir.mkdirs()

        var expectedSha = ""
        if (rel.sumsUrl.isNotBlank()) {
            try {
                val sr = Request.Builder().url(rel.sumsUrl).header("User-Agent", "FrameGlean-Android").build()
                c.newCall(sr).execute().use { r ->
                    if (r.isSuccessful) expectedSha = parseSha256FromSums(r.body?.string().orEmpty(), rel.apkName)
                }
            } catch (_: Exception) { /* 下方按 APK 下载与可选校验处理 */ }
        }

        val finalFile = File(destDir, rel.apkName)
        val part = File(destDir, rel.apkName + ".part")
        if (part.exists()) part.delete()

        val req = Request.Builder().url(rel.apkUrl).header("User-Agent", "FrameGlean-Android").build()
        try {
            c.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("下载 APK 失败：HTTP ${r.code}")
                val body = r.body ?: throw IOException("empty apk body")
                val total = if (body.contentLength() > 0) body.contentLength() else rel.apkSize
                var got = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (total > 0) onProgress((got.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                if (total > 0 && got != total) throw IOException("APK 下载不完整（$got/$total）")
            }
            if (part.length() < 1024) throw IOException("APK 文件异常过小")
            if (expectedSha.isNotBlank()) {
                val actual = sha256File(part)
                if (!actual.equals(expectedSha, ignoreCase = true)) {
                    throw IOException("SHA-256 校验失败：期望 $expectedSha，实际 $actual")
                }
            }
            if (finalFile.exists()) finalFile.delete()
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            onProgress(1f)
            finalFile
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }

    /**
     * 触发安装；返回 true 表示已弹出系统安装确认页，false 表示跳转去「允许安装未知应用」设置页（用户授权后需回来再点一次）。
     */
    fun installApk(ctx: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            return false
        }
        val authority = ctx.packageName + ".fileprovider"
        val uri = FileProvider.getUriForFile(ctx, authority, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        return true
    }
}
