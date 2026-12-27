'use strict';

/**
 * 宿主 → 涌现浏览器侧车的环境变量契约。
 *
 * 这一层是纯函数：只负责把 FrameGlean 的设置翻译成侧车可消费的 env，
 * 不启动进程、不发 HTTP、也不读 Electron API，方便单测与契约审查。
 */

const path = require('node:path');

const VISION_ENV_MAP = Object.freeze({
  baseUrl: 'VISION_BASE_URL',
  model: 'VISION_MODEL',
  apiKey: 'VISION_API_KEY',
  server: 'VISION_LLAMA_SERVER',
  modelPath: 'VISION_MODEL_PATH',
  mmprojPath: 'VISION_MMPROJ_PATH',
  gpuLayers: 'VISION_GPU_LAYERS',
  port: 'VISION_PORT',
  ctxSize: 'VISION_CTX',
  autostart: 'VISION_AUTOSTART',
  extraArgs: 'VISION_EXTRA_ARGS',
  cacheType: 'VISION_CACHE_TYPE',
  threads: 'VISION_THREADS',
  timeoutMs: 'VISION_TIMEOUT_MS',
});

const HOST_LLM_KEYS = Object.freeze(['LLM_API_KEY', 'LLM_BASE_URL', 'LLM_MODEL', 'LLM_PROVIDER']);

function clampConcurrency(value) {
  const n = Number(value);
  if (!Number.isFinite(n) || n === 0) return 3;
  return Math.max(1, Math.min(6, Math.round(n)));
}

function sanitizeAiKey(value) {
  return String(value || '').replace(/[\s\u200b-\u200d\ufeff"'`]/g, '');
}

/**
 * @param {object} input
 * @param {Record<string,string|undefined>} [input.baseEnv] 宿主进程环境（不会原地修改）
 * @param {number|string} input.port 侧车监听端口
 * @param {string} input.userDataDir Electron userData 目录
 * @param {{maxConcurrent?: number|string}} [input.agent]
 * @param {{apiKey?: string, baseUrl?: string, model?: string}} [input.ai]
 * @param {Record<string, unknown>} [input.vision]
 * @returns {Record<string, string|undefined>}
 */
function buildSidecarEnv({ baseEnv = process.env, port, userDataDir, agent = {}, ai = {}, vision = {} } = {}) {
  const env = {
    ...baseEnv,
    ELECTRON_RUN_AS_NODE: '1',
    PORT: String(port),
    HOST: '127.0.0.1',
    DATA_DIR: path.join(userDataDir, 'emerge-data'),
    COLLECT_PROFILE_DIR: path.join(userDataDir, 'emerge-profile'),
    BROWSER_ENGINE: 'chromium',
    HEADLESS: 'true',
    // 后台 AI 浏览器强制静音：干活过程零声音，完成提示音由桌面端统一播放
    MUTE_AUDIO: '1',
    MAX_CONCURRENT_RUNS: String(clampConcurrency((agent || {}).maxConcurrent)),
    EMERGE_AUTH_TOKEN: '',
    LOG_LEVEL: 'info',
  };
  // 不让宿主环境里遗留的 LLM_* 穿透到侧车，全部由下面的显式配置重建
  for (const key of HOST_LLM_KEYS) delete env[key];
  // AI 模型：沿用 FrameGlean 设置里的 AI 接口（与 AI 拆解共用）；未配置时回退侧车 .env / 离线演示策略
  const aiCfg = ai || {};
  const aiKey = sanitizeAiKey(aiCfg.apiKey);
  if (aiCfg.baseUrl) env.LLM_BASE_URL = String(aiCfg.baseUrl).trim();
  if (aiCfg.model) env.LLM_MODEL = String(aiCfg.model).trim();
  if (aiKey) env.LLM_API_KEY = aiKey;
  if (aiCfg.baseUrl && aiCfg.model) env.LLM_PROVIDER = 'openai';
  const visionCfg = vision || {};
  for (const [settingKey, envKey] of Object.entries(VISION_ENV_MAP)) {
    const value = visionCfg[settingKey];
    if (value !== undefined && value !== null && value !== '') env[envKey] = String(value);
  }
  // 用户显式配置的 Chrome / Edge 可执行文件路径 → 侧车 findChromeExecutable 第一优先级候选
  const chromePath = String((agent || {}).chromePath || '').trim();
  if (chromePath) env.CHROME_PATH = chromePath;
  return env;
}

/**
 * 侧车目录候选顺序：打包资源目录 → 应用根目录内同步副本 → 开发期源码仓库。
 * @param {object} input
 * @param {boolean|undefined} [input.defaultApp]
 * @param {string} [input.resourcesPath]
 * @param {string} input.appRoot FrameGlean 应用根目录（原 emerge.js 的 __dirname）
 * @returns {string[]}
 */
function sidecarDirCandidates({ defaultApp = process.defaultApp, resourcesPath = process.resourcesPath, appRoot } = {}) {
  const candidates = [];
  if (!defaultApp && resourcesPath) candidates.push(path.join(resourcesPath, 'emerge-browser'));
  if (!appRoot) return candidates;
  candidates.push(path.join(appRoot, 'emerge-browser'));
  candidates.push(path.join(appRoot, '..', '涌现', '项目', '涌现浏览器'));
  return candidates;
}

/**
 * @param {object} input 同 sidecarDirCandidates，另加 exists 依赖便于测试
 * @param {(file: string) => boolean} [exists]
 * @returns {string} 找不到时返回空字符串
 */
function resolveSidecarDir({ defaultApp, resourcesPath, appRoot, exists = require('node:fs').existsSync } = {}) {
  for (const dir of sidecarDirCandidates({ defaultApp, resourcesPath, appRoot })) {
    try {
      if (dir && exists(path.join(dir, 'src', 'index.mjs'))) return dir;
    } catch (_) { /* 继续尝试下一个候选 */ }
  }
  return '';
}

module.exports = {
  VISION_ENV_MAP,
  HOST_LLM_KEYS,
  buildSidecarEnv,
  sidecarDirCandidates,
  resolveSidecarDir,
  sanitizeAiKey,
  clampConcurrency,
};
