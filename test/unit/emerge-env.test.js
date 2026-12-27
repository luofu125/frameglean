'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { buildSidecarEnv, sidecarDirCandidates, resolveSidecarDir, sanitizeAiKey } = require('../../src/bridge/emerge-env');

test('buildSidecarEnv：默认契约、AI 清洗、视觉映射与并发夹取', () => {
  const baseEnv = { PATH: 'C:/bin', LLM_MODEL: 'stale', LLM_API_KEY: 'leak', VISION_PORT: '1', KEEP_ME: 'yes' };
  const env = buildSidecarEnv({
    baseEnv,
    port: 4321,
    userDataDir: path.join('C:', 'data'),
    agent: { maxConcurrent: 9 },
    ai: { baseUrl: ' https://llm.example/v1 ', model: ' model-x ', apiKey: ' sk-abc\u200b\n" ' },
    vision: { baseUrl: 'http://127.0.0.1:8081', model: '', apiKey: 'vk', gpuLayers: 0, autostart: false, unknown: 'ignored' },
  });

  assert.equal(env.KEEP_ME, 'yes');
  assert.equal(env.ELECTRON_RUN_AS_NODE, '1');
  assert.equal(env.PORT, '4321');
  assert.equal(env.HOST, '127.0.0.1');
  assert.equal(env.DATA_DIR, path.join('C:', 'data', 'emerge-data'));
  assert.equal(env.COLLECT_PROFILE_DIR, path.join('C:', 'data', 'emerge-profile'));
  assert.equal(env.BROWSER_ENGINE, 'chromium');
  assert.equal(env.HEADLESS, 'true');
  assert.equal(env.MUTE_AUDIO, '1');
  assert.equal(env.MAX_CONCURRENT_RUNS, '6');
  assert.equal(env.EMERGE_AUTH_TOKEN, '');
  assert.equal(env.LLM_BASE_URL, 'https://llm.example/v1');
  assert.equal(env.LLM_MODEL, 'model-x');
  assert.equal(env.LLM_API_KEY, 'sk-abc');
  assert.equal(env.LLM_PROVIDER, 'openai');
  assert.equal(env.VISION_BASE_URL, 'http://127.0.0.1:8081');
  assert.equal(env.VISION_API_KEY, 'vk');
  assert.equal(env.VISION_GPU_LAYERS, '0');
  assert.equal(env.VISION_AUTOSTART, 'false');
  assert.equal(env.VISION_MODEL, undefined, '空字符串不写入');
  assert.equal(env.VISION_UNKNOWN, undefined);
  // 不污染调用方环境，也不把宿主遗留 LLM_* 透传出去
  assert.equal(baseEnv.LLM_MODEL, 'stale');
  assert.equal(baseEnv.LLM_API_KEY, 'leak');
});

test('buildSidecarEnv：未配置 AI 时清空宿主 LLM_*，并发非法/越界回退 3', () => {
  const env = buildSidecarEnv({
    baseEnv: { LLM_API_KEY: 'leak', LLM_BASE_URL: 'leak', LLM_MODEL: 'leak', LLM_PROVIDER: 'openai' },
    port: 1,
    userDataDir: 'u',
    agent: { maxConcurrent: 'oops' },
  });
  for (const key of ['LLM_API_KEY', 'LLM_BASE_URL', 'LLM_MODEL', 'LLM_PROVIDER']) assert.equal(env[key], undefined);
  assert.equal(env.MAX_CONCURRENT_RUNS, '3');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { maxConcurrent: 0 } }).MAX_CONCURRENT_RUNS, '3');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { maxConcurrent: -5 } }).MAX_CONCURRENT_RUNS, '1');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u' }).LLM_PROVIDER, undefined);
  // 小数并发必须四舍五入为整数字符串，不能向侧车传 '2.7'
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { maxConcurrent: 2.7 } }).MAX_CONCURRENT_RUNS, '3');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { maxConcurrent: '2.2' } }).MAX_CONCURRENT_RUNS, '2');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { maxConcurrent: 0.4 } }).MAX_CONCURRENT_RUNS, '1');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { maxConcurrent: Infinity } }).MAX_CONCURRENT_RUNS, '3');
});

test('buildSidecarEnv：agent.chromePath 非空映射为 CHROME_PATH，空白时不强行设置', () => {
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { chromePath: '  D:\\Chrome\\chrome.exe ' } }).CHROME_PATH, 'D:\\Chrome\\chrome.exe');
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u', agent: { chromePath: '   ' } }).CHROME_PATH, undefined);
  assert.equal(buildSidecarEnv({ baseEnv: {}, port: 1, userDataDir: 'u' }).CHROME_PATH, undefined);
});

test('sanitizeAiKey 去除空白、零宽字符与引号', () => {
  assert.equal(sanitizeAiKey(' sk-\u200bA1 "\n` '), 'sk-A1');
  assert.equal(sanitizeAiKey(null), '');
});

test('sidecarDirCandidates / resolveSidecarDir：候选顺序与回退', () => {
  const appRoot = path.join('E:', 'app');
  assert.deepEqual(
    sidecarDirCandidates({ defaultApp: true, appRoot }),
    [path.join(appRoot, 'emerge-browser'), path.join(appRoot, '..', '涌现', '项目', '涌现浏览器')],
  );
  assert.deepEqual(
    sidecarDirCandidates({ defaultApp: false, resourcesPath: path.join('C:', 'resources'), appRoot })[0],
    path.join('C:', 'resources', 'emerge-browser'),
  );
  assert.equal(
    resolveSidecarDir({ defaultApp: true, appRoot, exists: (f) => f === path.join(appRoot, 'emerge-browser', 'src', 'index.mjs') }),
    path.join(appRoot, 'emerge-browser'),
  );
  assert.equal(resolveSidecarDir({ defaultApp: true, appRoot, exists: () => false }), '');
});
