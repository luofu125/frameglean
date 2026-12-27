package com.luofu125.frameglean

import java.io.File
import java.util.Locale
import kotlin.math.floor
import kotlin.math.round

/**
 * ffmpeg 参数规划（DEC-07：与桌面 renderer/app.js TOOLS.build 同参数时输出规格、编码/码率与文件命名一致）。
 * 参数以独立字符串数组传给 ffmpeg-kit，绝不经过 shell 拼接。
 * 唯一有意的平台实现差异：添加文字在 Android 上用系统字体渲染透明 PNG 再 overlay（避免 Android ffmpeg 无 fontconfig 导致中文乱码），
 * 位置/字号/阴影语义与桌面 drawtext 一致，音轨同为 `-c:a copy`。
 */
data class Probe(val duration: Double, val width: Int, val height: Int, val audio: Boolean, val summary: String = "")
data class Plan(val args: List<String>, val file: File, val multiple: Boolean = false)
class Problem(val label: Int) : Exception()

private fun cleanNum(d: Double): String =
    if (d.isFinite() && d == floor(d)) d.toLong().toString() else String.format(Locale.US, "%.4f", d).trimEnd('0').trimEnd('.')

fun plan(tool: Tool, input: File, second: File?, dir: File, probe: Probe, options: Map<String, String>): Plan {
    val values = tool.fields(options).associate { field ->
        val value = options[field.key] ?: field.initial
        if (field.choices.isNotEmpty() && value !in field.choices) throw Problem(R.string.invalid)
        field.key to value
    }
    fun v(key: String) = values.getValue(key)
    fun num(key: String, min: Double, max: Double): Double {
        val mx = if (max < min) min else max
        return v(key).replace(',', '.').toDoubleOrNull()?.takeIf { it in min..mx } ?: throw Problem(R.string.invalid)
    }
    fun int(key: String, min: Int, max: Int): Int {
        val mx = if (max < min) min else max
        return v(key).toIntOrNull()?.takeIf { it in min..mx } ?: throw Problem(R.string.invalid)
    }

    val duration = probe.duration.takeIf { it > 0 && it.isFinite() } ?: 86400.0
    val pre = mutableListOf<String>()
    val qualityArgs = mutableListOf<String>()
    fun source(file: File) = listOf("-protocol_whitelist", "file,pipe", "-i", file.absolutePath)
    fun preSeek(key: String = "start"): Double {
        val s = num(key, 0.0, duration - 0.001)
        pre += listOf("-ss", cleanNum(s))
        return s
    }

    val args = mutableListOf<String>()
    fun add(vararg a: String) { args.addAll(a) }
    var ext = "mp4"
    var multiple = false
    var suffix = ""

    fun positionPip(key: String = "pos", margin: Int = 16) = when (v(key)) {
        "tl" -> "$margin:$margin"
        "tr" -> "W-w-$margin:$margin"
        "bl" -> "$margin:H-h-$margin"
        "c", "center" -> "(W-w)/2:(H-h)/2"
        else -> "W-w-$margin:H-h-$margin"
    }
    fun positionText() = when (v("pos")) {
        "tl" -> "24:24"
        "tc" -> "(W-w)/2:24"
        "tr" -> "W-w-24:24"
        "bc" -> "(W-w)/2:H-h-24"
        "br" -> "W-w-24:H-h-24"
        else -> "24:H-h-24" // bl default
    }
    fun rectNamed(border: Int): String {
        val maxX = (probe.width - border - 2).coerceAtLeast(border)
        val maxY = (probe.height - border - 2).coerceAtLeast(border)
        val x = int("x", border, maxX)
        val y = int("y", border, maxY)
        val maxW = (probe.width - x - border).coerceAtLeast(2)
        val maxH = (probe.height - y - border).coerceAtLeast(2)
        var w = int("w", 2, maxW)
        var h = int("h", 2, maxH)
        w = minOf(w / 2 * 2, maxW / 2 * 2).coerceAtLeast(2)
        h = minOf(h / 2 * 2, maxH / 2 * 2).coerceAtLeast(2)
        return "x=$x:y=$y:w=$w:h=$h"
    }

    val base = input.name.substringBeforeLast('.').ifBlank { input.nameWithoutExtension.ifBlank { "video" } }
    if (tool !in listOf(Tool.Audio, Tool.Subtitle, Tool.Convert) && probe.width == 0) throw Problem(R.string.no_video)

    when (tool) {
        Tool.Audio, Tool.Convert -> {
            if (tool == Tool.Audio) {
                val fmtRaw = v("fmt")
                if (fmtRaw == "copy" || fmtRaw == "MKA") {
                    if (!probe.audio) throw Problem(R.string.no_audio)
                    ext = "mka"; suffix = "_audio"
                    add("-vn", "-c:a", "copy")
                } else {
                    if (!probe.audio) throw Problem(R.string.no_audio)
                    ext = fmtRaw.lowercase()
                    val codec = mapOf("mp3" to "libmp3lame", "m4a" to "aac", "wav" to "pcm_s16le", "flac" to "flac").getValue(ext)
                    suffix = "_audio"
                    add("-vn", "-c:a", codec)
                    if (ext == "mp3" || ext == "m4a") add("-b:a", values["bitrate"] ?: "192k")
                }
            } else {
                val t = v("fmt").lowercase()
                ext = t
                if (t == "mp3") {
                    if (!probe.audio) throw Problem(R.string.no_audio)
                    add("-vn", "-c:a", "libmp3lame", "-b:a", "192k"); suffix = "_audio"
                } else if (values["copy"] == "copy") {
                    add("-c", "copy"); suffix = "_remux"
                } else when (t) {
                    "webm" -> { add("-c:v", "libvpx-vp9", "-crf", "32", "-b:v", "0", "-c:a", "libopus", "-b:a", "128k"); suffix = "_webm" }
                    "avi" -> { add("-c:v", "mpeg4", "-q:v", "4", "-c:a", "libmp3lame", "-b:a", "192k"); suffix = "_avi" }
                    else -> { add("-c:v", "libx264", "-crf", "21", "-preset", "medium", "-c:a", "aac", "-b:a", "192k"); suffix = "_$t" }
                }
            }
        }

        Tool.Cover -> {
            ext = v("fmt").lowercase()
            preSeek("start")
            add("-frames:v", "1", "-q:v", "2")
            suffix = "_cover"
        }

        Tool.Frames -> {
            ext = v("fmt").lowercase()
            if (v("mode") == "at") {
                preSeek("at")
                add("-frames:v", "1")
                if (ext == "jpg") qualityArgs += listOf("-q:v", cleanNum(num("quality", 1.0, 10.0)))
                suffix = "_${cleanNum(num("at", 0.0, duration - 0.001))}s"
            } else {
                multiple = true
                suffix = "_frame_%04d"
                val dur = probe.duration.takeIf { it > 0 && it.isFinite() } ?: 1.0
                if (v("mode") == "count") {
                    val n = int("count", 1, 2000)
                    val fps = n / dur
                    if (fps > 1000) throw Problem(R.string.frame_limit)
                    add("-vf", String.format(Locale.US, "fps=%.6f", fps))
                } else {
                    val interval = num("interval", 0.1, 86400.0)
                    add("-vf", "fps=1/${cleanNum(maxOf(0.1, interval))}")
                }
                if (ext == "jpg") qualityArgs += listOf("-q:v", cleanNum(num("quality", 1.0, 10.0)))
            }
        }

        Tool.Compress -> {
            val preset = v("preset")
            val crfPreset = when (preset) { "high" -> 20; "low" -> 28; else -> 23 }
            val crfIn = int("crf", 16, 34)
            val crf = if (preset == "medium" && crfIn != 23) crfIn else crfPreset
            val hevc = v("codec") == "H.265"
            add("-c:v", if (hevc) "libx265" else "libx264", "-crf", crf.toString(), "-preset", "medium")
            if (v("height") != "keep") {
                val targetH = v("height").removeSuffix("p").toInt()
                add("-vf", "scale=-2:${minOf(targetH, probe.height) / 2 * 2}")
            }
            if (hevc) add("-tag:v", "hvc1")
            add("-c:a", "aac", "-b:a", v("ab"), "-movflags", "+faststart")
            suffix = "_compressed"
        }

        Tool.Gif -> {
            ext = "gif"
            preSeek("start")
            val durStr = cleanNum(num("duration", 0.1, 60.0))
            val vf = "fps=${v("fps")},scale=${v("width")}:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse"
            add("-t", durStr, "-vf", vf, "-loop", "0")
            suffix = "_anim"
        }

        Tool.Crop -> {
            val area = if (v("ratio") == "custom") {
                val maxX = (probe.width - 2).coerceAtLeast(0)
                val maxY = (probe.height - 2).coerceAtLeast(0)
                val x = int("x", 0, maxX); val y = int("y", 0, maxY)
                val w = int("w", 2, (probe.width - x).coerceAtLeast(2)).let { it - it % 2 }.coerceAtLeast(2)
                val h = int("h", 2, (probe.height - y).coerceAtLeast(2)).let { it - it % 2 }.coerceAtLeast(2)
                "$w:$h:$x:$y"
            } else {
                val (rw, rh) = v("ratio").split(':').map { it.toInt() }
                val target = rw.toDouble() / rh
                val cur = probe.width.toDouble() / probe.height.toDouble()
                var cw: Int; var ch: Int
                if (cur > target) { ch = probe.height; cw = round(probe.height * target).toInt() }
                else { cw = probe.width; ch = round(probe.width / target).toInt() }
                cw -= cw % 2; ch -= ch % 2
                if (cw < 2 || ch < 2) throw Problem(R.string.invalid)
                val x = round((probe.width - cw) / 2.0).toInt()
                val y = round((probe.height - ch) / 2.0).toInt()
                "$cw:$ch:$x:$y"
            }
            add("-vf", "crop=$area")
            suffix = "_crop"
        }

        Tool.Rotate -> {
            val filters = mutableListOf<String>()
            when (v("rotation")) {
                "90°" -> filters += "transpose=1"
                "180°" -> { filters += "transpose=1"; filters += "transpose=1" }
                "270°" -> filters += "transpose=2"
            }
            when (v("flip")) { "h" -> filters += "hflip"; "v" -> filters += "vflip" }
            if (filters.isNotEmpty()) add("-vf", filters.joinToString(","))
            add("-c:a", "copy")
            suffix = "_rot"
        }

        Tool.Delogo -> {
            add("-vf", "delogo=${rectNamed(0)}", "-c:a", "copy")
            suffix = "_delogo"
        }

        Tool.Text -> {
            val caption = v("text").trim()
            if (caption.isEmpty() || caption.length > 256) throw Problem(R.string.invalid)
            int("size", 8, 200)
            add("-filter_complex", "[0:v][1:v]overlay=${positionText()}[v]", "-map", "[v]", "-map", "0:a?", "-c:a", "copy")
            suffix = "_text"
        }

        Tool.Pip -> {
            val scale = int("scale", 10, 60) / 100.0
            val fc = "[1:v]scale=iw*${String.format(Locale.US, "%.2f", scale)}:-2[ov];[0:v][ov]overlay=${positionPip("pos", 16)}:shortest=1[v]"
            add("-filter_complex", fc, "-map", "[v]", "-map", "0:a?", "-c:a", "aac")
            suffix = "_pip"
        }

        Tool.Trim -> {
            val s = preSeek("start")
            val dur = if (v("end").isNotBlank()) (num("end", s + 0.001, duration) - s).coerceAtLeast(0.1) else (duration - s).coerceAtLeast(0.1)
            add("-t", cleanNum(dur))
            if (v("copy") == "copy") add("-c", "copy")
            else add("-c:v", "libx264", "-crf", "20", "-preset", "medium", "-c:a", "aac", "-b:a", "192k")
            suffix = "_clip"
        }

        Tool.Speed -> {
            val s = num("speed", 0.25, 4.0)
            val videoChain = "[0:v]setpts=PTS/${cleanNum(s)}[v]"
            val chains = mutableListOf(videoChain)
            val maps = mutableListOf("-map", "[v]")
            if (probe.audio) {
                val parts = mutableListOf<String>()
                var rest = s
                while (rest > 2.0) { parts.add("atempo=2"); rest /= 2.0 }
                while (rest < 0.5) { parts.add("atempo=0.5"); rest /= 0.5 }
                parts.add(String.format(Locale.US, "atempo=%.4f", rest))
                chains.add("[0:a]" + parts.joinToString(",") + "[a]")
                maps.add("-map"); maps.add("[a]")
            }
            add("-filter_complex", chains.joinToString(";"), *maps.toTypedArray(), "-c:v", "libx264", "-crf", "20", "-preset", "medium", "-c:a", "aac")
            suffix = "_${cleanNum(s)}x"
        }

        Tool.Mix -> {
            val bg = String.format(Locale.US, "%.2f", int("gain", 0, 200) / 100.0)
            val fc = if (probe.audio && v("mode") == "mix") {
                val ori = String.format(Locale.US, "%.2f", int("oriVol", 0, 200) / 100.0)
                "[0:a]volume=$ori[a0];[1:a]volume=$bg[a1];[a0][a1]amix=inputs=2:duration=first:dropout_transition=0[a]"
            } else {
                "[1:a]volume=$bg[a]"
            }
            add("-filter_complex", fc, "-map", "0:v", "-map", "[a]", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest")
            suffix = "_audio"
        }

        Tool.Subtitle -> {
            if (!probe.audio) throw Problem(R.string.no_audio)
            ext = "pcm"; suffix = "_subtitle"
            add("-vn", "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", "-f", "s16le")
        }

        else -> throw Problem(R.string.invalid)
    }

    val name = base + suffix + "." + ext
    val output = File(dir, name)
    val secondSrc = when (tool) {
        Tool.Pip, Tool.Mix -> source(second ?: throw Problem(R.string.second))
        Tool.Text -> source(File(dir, "caption.png"))
        else -> emptyList()
    }
    val fullArgs = pre + source(input) + secondSrc + args + qualityArgs + output.absolutePath
    return Plan(fullArgs, output, multiple)
}
