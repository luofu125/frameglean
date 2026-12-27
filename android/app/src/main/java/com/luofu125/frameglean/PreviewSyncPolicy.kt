package com.luofu125.frameglean

/**
 * 双流从属同步纯规则（对应桌面「视频为主时钟、音频跟随」策略）：
 * - 视频缓冲/未播放时音频立即暂停（避免画面卡住声音还在跑）；
 * - 两侧都在播时：漂移 > 450ms 直接 seek 对齐；80..450ms 用 ±6% 微调语速平滑追帧；其余恢复 1.0x。
 * 纯 Kotlin 值类型，不依赖 MediaPlayer，便于 JUnit 直接测试。
 */
object PreviewSyncPolicy {
    data class Inputs(
        val videoPosMs: Long,
        val audioPosMs: Long,
        val videoPlaying: Boolean,
        val videoBuffering: Boolean,
        val audioPlaying: Boolean,
        val audioSpeed: Float = 1.0f,
    )

    data class Output(
        val pauseAudio: Boolean = false,
        val startAudio: Boolean = false,
        val seekAudioToMs: Long? = null,
        val setAudioSpeed: Float? = null,
    )

    const val SEEK_THRESHOLD_MS = 450L
    const val SPEED_THRESHOLD_MS = 80L

    fun evaluate(i: Inputs): Output {
        val shouldRunAudio = i.videoPlaying && !i.videoBuffering
        if (!shouldRunAudio) {
            return if (i.audioPlaying) Output(pauseAudio = true) else Output()
        }
        if (!i.audioPlaying) {
            // 音频被暂停（例如此前视频缓冲过）：恢复播放前先把时钟拉齐
            val drift0 = kotlin.math.abs(i.audioPosMs - i.videoPosMs)
            return Output(startAudio = true, seekAudioToMs = if (drift0 > SPEED_THRESHOLD_MS) i.videoPosMs else null)
        }
        val drift = i.audioPosMs - i.videoPosMs // 正数表示音频跑快了
        val absDrift = kotlin.math.abs(drift)
        if (absDrift > SEEK_THRESHOLD_MS) {
            return Output(seekAudioToMs = i.videoPosMs, setAudioSpeed = 1.0f)
        }
        if (absDrift > SPEED_THRESHOLD_MS) {
            // 音频落后（drift<0）→ 略加速追赶；音频超前（drift>0）→ 略减速等视频
            val speed = if (drift < 0) 1.06f else 0.94f
            return if (kotlin.math.abs(i.audioSpeed - speed) > 0.005f) Output(setAudioSpeed = speed) else Output()
        }
        return if (kotlin.math.abs(i.audioSpeed - 1.0f) > 0.005f) Output(setAudioSpeed = 1.0f) else Output()
    }
}
