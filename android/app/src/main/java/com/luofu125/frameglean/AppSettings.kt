package com.luofu125.frameglean

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.roundToInt

/**
 * Android 本机设置存储与纯函数归一化（对应桌面 src/config/normalize.js 与 config.json）。
 * - 普通设置存 SharedPreferences("app_settings")；
 * - AI 配置（含 API Key）单独存 SharedPreferences("ai_local_only")，AndroidManifest 已 allowBackup=false，
 *   两个私有文件均不参与云备份，Key 也不会出现在界面输入框回显里（只显示掩码提示）。
 */

data class DownloadSettings(
    val maxThreads: Int = 16,
    val startThreads: Int = 6,
    val chunkKB: Int = 0,
    val autoExpand: Boolean = true,
) {
    fun toOpts(): DownloadOpts = DownloadOpts(
        threads = startThreads,
        maxThreads = maxThreads,
        chunkBytes = chunkKB * 1024,
        autoExpand = autoExpand,
    )
}

data class AiConfig(
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val preset: String = "",
) {
    val configured: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()
    val keyHint: String
        get() = when {
            apiKey.isBlank() -> ""
            apiKey.length < 8 -> "••••"
            else -> apiKey.take(4) + "••••" + apiKey.takeLast(4)
        }
}

private fun clampInt(v: Any?, lo: Int, hi: Int, dflt: Int): Int {
    val n = when (v) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull() ?: return dflt
        else -> return dflt
    }
    if (!n.isFinite()) return dflt
    return n.roundToInt().coerceIn(lo, hi)
}

fun normDownloadSettings(
    maxThreads: Any?,
    startThreads: Any?,
    chunkKB: Any?,
    autoExpand: Boolean = true,
): DownloadSettings {
    val mx = clampInt(maxThreads, 1, 32, 16)
    val st = minOf(mx, clampInt(startThreads, 1, 32, 6))
    val ck = clampInt(chunkKB, 0, 8192, 0)
    val validChunk = if (ck == 0 || ck >= 64) ck else 0
    return DownloadSettings(mx, st, validChunk, autoExpand)
}

object PreviewChannels {
    const val AUTO = "auto"
    const val DUAL = "dual"
    const val PROXY = "proxy"

    /** auto=单流优先/无音轨时回退，dual=双流从属同步，proxy=仅主视频流直连；桌面 merge 兼容映射到 auto。 */
    fun norm(raw: String?): String = when (raw) {
        DUAL -> DUAL
        PROXY -> PROXY
        AUTO, "merge" -> AUTO
        else -> AUTO
    }
}

fun cleanAiKey(raw: String?): String = (raw ?: "").replace(Regex("[\\s\\u200b-\\u200d\\ufeff\"'`]"), "")

class AppSettings private constructor(private val ctx: Context) {
    private val prefs: SharedPreferences = ctx.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private val aiPrefs: SharedPreferences = ctx.getSharedPreferences("ai_local_only", Context.MODE_PRIVATE)

    fun download(): DownloadSettings = normDownloadSettings(
        prefs.getInt("dl_max_threads", 16),
        prefs.getInt("dl_start_threads", 6),
        prefs.getInt("dl_chunk_kb", 0),
        prefs.getBoolean("dl_auto_expand", true),
    )

    fun saveDownload(d: DownloadSettings) {
        val n = normDownloadSettings(d.maxThreads, d.startThreads, d.chunkKB, d.autoExpand)
        prefs.edit()
            .putInt("dl_max_threads", n.maxThreads)
            .putInt("dl_start_threads", n.startThreads)
            .putInt("dl_chunk_kb", n.chunkKB)
            .putBoolean("dl_auto_expand", n.autoExpand)
            .apply()
    }

    fun previewChannel(): String = PreviewChannels.norm(prefs.getString("preview_channel", PreviewChannels.AUTO))

    fun savePreviewChannel(ch: String) {
        prefs.edit().putString("preview_channel", PreviewChannels.norm(ch)).apply()
    }

    fun customEndpoint(): String = prefs.getString("custom_endpoint", "").orEmpty().trim()

    fun saveCustomEndpoint(url: String) {
        prefs.edit().putString("custom_endpoint", url.trim().take(500)).apply()
    }

    fun ai(): AiConfig = AiConfig(
        baseUrl = aiPrefs.getString("ai_base_url", "").orEmpty(),
        model = aiPrefs.getString("ai_model", "").orEmpty(),
        apiKey = aiPrefs.getString("ai_api_key", "").orEmpty(),
        preset = aiPrefs.getString("ai_preset", "").orEmpty(),
    )

    /**
     * 保存 AI 配置：typedKey 为 null/空白时保留原 Key（与桌面「Key 留空不改」一致）；clearKey=true 显式清空。
     */
    fun saveAi(next: AiConfig, typedKey: String? = null, clearKey: Boolean = false) {
        val key = when {
            clearKey -> ""
            !typedKey.isNullOrBlank() -> cleanAiKey(typedKey)
            else -> aiPrefs.getString("ai_api_key", "").orEmpty()
        }
        aiPrefs.edit()
            .putString("ai_base_url", next.baseUrl.trim().take(500))
            .putString("ai_model", next.model.trim().take(200))
            .putString("ai_api_key", key.take(500))
            .putString("ai_preset", next.preset.take(40))
            .apply()
    }

    companion object {
        @Volatile private var instance: AppSettings? = null
        fun get(ctx: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(ctx.applicationContext).also { instance = it }
        }
    }
}
