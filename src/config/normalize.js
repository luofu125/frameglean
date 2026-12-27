'use strict';

/**
 * FrameGlean 配置归一化（纯函数，无 Electron / 文件系统依赖）。
 *
 * 配置 JSON 由用户手改、旧版本残留或前端异常值都可能越界；
 * 所有入口统一在这里夹取范围，避免各 IPC handler 各自为政。
 */

const clampInt = (n, lo, hi, dflt) => {
  const v = Number(n);
  if (!Number.isFinite(v)) return dflt;
  return Math.max(lo, Math.min(hi, Math.round(v)));
};

const PREVIEW_CHANNELS = Object.freeze(['auto', 'merge', 'dual', 'proxy']);
const AGENT_SOUNDS = Object.freeze(['chime', 'bell', 'marimba', 'arcade']);

function normAgent(raw) {
  const a = raw && typeof raw === 'object' ? raw : {};
  return {
    soundEnabled: a.soundEnabled !== false,
    sound: AGENT_SOUNDS.includes(a.sound) ? a.sound : 'chime',
    volume: clampInt(a.volume, 0, 100, 80),
    onlyBackground: !!a.onlyBackground,
    notifyOnError: !!a.notifyOnError,
    desktopNotify: !!a.desktopNotify,
    startOnAi: a.startOnAi !== false,
    maxConcurrent: clampInt(a.maxConcurrent, 1, 6, 3),
    chromePath: String(a.chromePath == null ? '' : a.chromePath).trim().slice(0, 500),
  };
}

function normDownload(raw) {
  const d = raw && typeof raw === 'object' ? raw : {};
  const maxThreads = clampInt(d.maxThreads, 1, 32, 16);
  const startThreads = Math.min(maxThreads, clampInt(d.startThreads, 1, 32, 6));
  const chunkKB = clampInt(d.chunkKB, 0, 8192, 0);
  const validChunk = chunkKB === 0 || chunkKB >= 64 ? chunkKB : 0;
  return { maxThreads, startThreads, chunkKB: validChunk, autoExpand: d.autoExpand !== false };
}

function normPreview(raw) {
  const p = raw && typeof raw === 'object' ? raw : {};
  return { channel: PREVIEW_CHANNELS.includes(p.channel) ? p.channel : 'auto' };
}

/* 内置浏览器与视觉模型设置（写入 config.json 的 vision；emerge 侧车通过 env 消费） */
function normVision(raw) {
  const v = raw && typeof raw === 'object' ? raw : {};
  const str = (x, max) => String(x == null ? '' : x).trim().slice(0, max);
  return {
    baseUrl: str(v.baseUrl, 500),
    model: str(v.model, 120),
    apiKey: str(v.apiKey, 500),
    server: str(v.server, 500),
    modelPath: str(v.modelPath, 500),
    mmprojPath: str(v.mmprojPath, 500),
    port: clampInt(v.port, 1, 65535, 8081),
    gpuLayers: clampInt(v.gpuLayers, 0, 999, 99),
    ctxSize: clampInt(v.ctxSize, 256, 262144, 8192),
    timeoutMs: clampInt(v.timeoutMs, 5000, 600000, 120000),
    autostart: v.autostart !== false,
    extraArgs: str(v.extraArgs, 300),
    cacheType: str(v.cacheType, 40),
    threads: clampInt(v.threads, 0, 256, 0),
  };
}

function downloadOptsFromConfig(cfg) {
  const d = normDownload((cfg || {}).download);
  return {
    threads: d.startThreads,
    maxThreads: d.maxThreads,
    chunkBytes: d.chunkKB > 0 ? d.chunkKB * 1024 : 0,
    autoExpand: d.autoExpand,
  };
}

module.exports = {
  clampInt,
  PREVIEW_CHANNELS,
  AGENT_SOUNDS,
  normAgent,
  normDownload,
  normPreview,
  normVision,
  downloadOptsFromConfig,
};
