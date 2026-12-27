"""合成 FrameGlean AI 完成提示音（原创，纯数学合成，无外部音频版权依赖）

输出到 assets/sounds/：
  chime.wav    BitComet 经典风格：清脆金属铃质感上扬双音（C6 -> G6 纯五度上行）
  bell.wav     水晶单铃：只叮一声的清亮单音（E6 + 金属泛音自然衰减）
  marimba.wav  柔和木琴：温润不吵的木琴双音（G5 -> D6）
  arcade.wav   轻快三音：明亮上扬三连音（C6 -> E6 -> G6）
"""
import math
import struct
import wave
from pathlib import Path

SR = 44100
OUT = Path(__file__).resolve().parent.parent / "assets" / "sounds"


def bell_note(t, freq, partials, attack=0.004):
    """bell_note: t 为音符开始后的秒数（t<0 返回 0）。partials: [(倍频, 幅度, 衰减 tau 秒), ...]"""
    if t < 0:
        return 0.0
    env = 1.0 - math.exp(-t / attack)
    val = 0.0
    for ratio, amp, tau in partials:
        # 极轻微失谐让铃声有自然光泽而非干电子音
        f1 = freq * ratio
        f2 = f1 * 1.0015
        beat = 0.5 * (math.sin(2 * math.pi * f1 * t) + math.sin(2 * math.pi * f2 * t))
        val += amp * beat * math.exp(-t / tau)
    return env * val


def marimba_note(t, freq, attack=0.002):
    if t < 0:
        return 0.0
    env = 1.0 - math.exp(-t / attack)
    return env * (
        1.0 * math.sin(2 * math.pi * freq * t) * math.exp(-t / 0.13)
        + 0.24 * math.sin(2 * math.pi * freq * 4.0 * t) * math.exp(-t / 0.028)
        + 0.05 * math.sin(2 * math.pi * freq * 9.2 * t) * math.exp(-t / 0.008)
    )


def pluck_note(t, freq, attack=0.003):
    if t < 0:
        return 0.0
    env = 1.0 - math.exp(-t / attack)
    return env * (
        1.0 * math.sin(2 * math.pi * freq * t) * math.exp(-t / 0.16)
        + 0.18 * math.sin(2 * math.pi * freq * 2.0 * t) * math.exp(-t / 0.08)
        + 0.10 * math.sin(2 * math.pi * freq * 3.0 * t) * math.exp(-t / 0.05)
    )


def render(name, duration, fn, peak_target=0.82):
    n = int(SR * duration)
    raw = [0.0] * n
    for i in range(n):
        t = i / SR
        raw[i] = fn(t)
    peak = max(abs(v) for v in raw) or 1.0
    scale = peak_target / peak
    # 末尾 50ms 平滑淡出，杜绝截断咔哒声
    fade_n = int(SR * 0.05)
    samples = []
    for i in range(n):
        v = raw[i] * scale
        if i > n - fade_n:
            v *= (n - i) / fade_n
        samples.append(int(max(-1.0, min(1.0, v)) * 32767))
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / name
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(b"".join(struct.pack("<h", s) for s in samples))
    print(f"{path.name}: {duration:.2f}s, {path.stat().st_size} bytes, peak={max(abs(s) for s in samples)}")


if __name__ == "__main__":
    metal = [(1.0, 1.0, 0.24), (2.0, 0.26, 0.09), (2.756, 0.14, 0.045), (4.07, 0.05, 0.02)]
    render(
        "chime.wav",
        0.85,
        lambda t: bell_note(t, 1046.50, metal) + bell_note(t - 0.135, 1567.98, [(1.0, 1.05, 0.30), (2.0, 0.22, 0.10), (2.756, 0.09, 0.05)]),
    )
    render(
        "bell.wav",
        1.15,
        lambda t: bell_note(t, 1318.51, [(1.0, 1.0, 0.40), (2.0, 0.20, 0.16), (2.76, 0.14, 0.09), (5.4, 0.04, 0.03)]),
        peak_target=0.80,
    )
    render(
        "marimba.wav",
        0.65,
        lambda t: marimba_note(t, 783.99) + marimba_note(t - 0.13, 1174.66),
        peak_target=0.80,
    )
    render(
        "arcade.wav",
        0.60,
        lambda t: pluck_note(t, 1046.50) + pluck_note(t - 0.075, 1318.51) + pluck_note(t - 0.15, 1567.98),
        peak_target=0.80,
    )
