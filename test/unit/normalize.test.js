'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  clampInt,
  normAgent,
  normDownload,
  normPreview,
  normVision,
  downloadOptsFromConfig,
} = require('../../src/config/normalize');

test('clampInt：NaN/Infinity 回退默认值，其余四舍五入并夹取', () => {
  assert.equal(clampInt('oops', 1, 10, 5), 5);
  assert.equal(clampInt(undefined, 1, 10, 5), 5);
  assert.equal(clampInt(Infinity, 1, 10, 5), 5);
  assert.equal(clampInt(0, 1, 10, 5), 1);
  assert.equal(clampInt(99, 1, 10, 5), 10);
  assert.equal(clampInt('4.6', 1, 10, 5), 5);
});

test('normAgent：默认值、枚举与布尔严格性', () => {
  assert.deepEqual(normAgent(null), {
    soundEnabled: true, sound: 'chime', volume: 80, onlyBackground: false,
    notifyOnError: false, desktopNotify: false, startOnAi: true, maxConcurrent: 3, chromePath: '',
  });
  assert.deepEqual(normAgent({ soundEnabled: false, sound: 'arcade', volume: 999, onlyBackground: 1, notifyOnError: true, desktopNotify: 'yes', startOnAi: false, maxConcurrent: 0, chromePath: '  D:\\Chrome\\chrome.exe  ' }), {
    soundEnabled: false, sound: 'arcade', volume: 100, onlyBackground: true,
    notifyOnError: true, desktopNotify: true, startOnAi: false, maxConcurrent: 1, chromePath: 'D:\\Chrome\\chrome.exe',
  });
  assert.equal(normAgent({ sound: 'noise', maxConcurrent: 10 }).sound, 'chime');
  assert.equal(normAgent({ maxConcurrent: 10 }).maxConcurrent, 6);
});

test('normDownload：startThreads 不超过 maxThreads，chunkKB 小于 64 归零', () => {
  assert.deepEqual(normDownload({}), { maxThreads: 16, startThreads: 6, chunkKB: 0, autoExpand: true });
  assert.deepEqual(normDownload({ maxThreads: 3, startThreads: 20, chunkKB: 32, autoExpand: false }), {
    maxThreads: 3, startThreads: 3, chunkKB: 0, autoExpand: false,
  });
  assert.equal(normDownload({ chunkKB: 64 }).chunkKB, 64);
  assert.equal(normDownload({ maxThreads: 99, startThreads: 99 }).maxThreads, 32);
  assert.equal(normDownload({ maxThreads: 99, startThreads: 99 }).startThreads, 32);
});

test('normPreview 与 downloadOptsFromConfig 的边界', () => {
  assert.deepEqual(normPreview(undefined), { channel: 'auto' });
  assert.deepEqual(normPreview({ channel: 'proxy' }), { channel: 'proxy' });
  assert.deepEqual(normPreview({ channel: 'raw' }), { channel: 'auto' });
  assert.deepEqual(downloadOptsFromConfig({ download: { maxThreads: 8, startThreads: 4, chunkKB: 128 } }), {
    threads: 4, maxThreads: 8, chunkBytes: 131072, autoExpand: true,
  });
  assert.equal(downloadOptsFromConfig(null).chunkBytes, 0);
});

test('normVision：字符串截断/裁剪、数值夹取、autostart 默认 true', () => {
  assert.deepEqual(normVision({}), {
    baseUrl: '', model: '', apiKey: '', server: '', modelPath: '', mmprojPath: '',
    port: 8081, gpuLayers: 99, ctxSize: 8192, timeoutMs: 120000, autostart: true,
    extraArgs: '', cacheType: '', threads: 0,
  });
  const v = normVision({
    baseUrl: '  ' + 'x'.repeat(600) + '  ', model: 'm'.repeat(200), apiKey: 'k', server: 's',
    modelPath: 'mp', mmprojPath: 'mm', port: 70000, gpuLayers: -1, ctxSize: 10, timeoutMs: 1, autostart: false,
  });
  assert.equal(v.baseUrl.length, 500);
  assert.equal(v.model.length, 120);
  assert.equal(v.apiKey, 'k');
  assert.equal(v.port, 65535);
  assert.equal(v.gpuLayers, 0);
  assert.equal(v.ctxSize, 256);
  assert.equal(v.timeoutMs, 5000);
  assert.equal(v.autostart, false);
});

test('normVision 与 VISION_ENV_MAP 字段一一对应，不在 config:set 往返中丢字段', () => {
  const { VISION_ENV_MAP } = require('../../src/bridge/emerge-env');
  assert.deepEqual(Object.keys(normVision({})).sort(), Object.keys(VISION_ENV_MAP).sort());
  const input = { extraArgs: '  --n-predict 200  ', cacheType: 'q8_0', threads: 999 };
  // 模拟 main.js config:set 的合并写法
  const merged = normVision({ ...normVision({}), ...input });
  assert.equal(merged.extraArgs, '--n-predict 200');
  assert.equal(merged.cacheType, 'q8_0');
  assert.equal(merged.threads, 256);
  assert.equal(normVision({ threads: -3 }).threads, 0);
  assert.equal(normVision({ threads: 'abc' }).threads, 0);
});
