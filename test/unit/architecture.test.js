'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.resolve(__dirname, '..', '..');
const read = (rel) => fs.readFileSync(path.join(ROOT, rel), 'utf8');

test('配置归一化层是纯函数，不依赖 Electron/文件系统/进程', () => {
  const src = read('src/config/normalize.js');
  assert.doesNotMatch(src, /require\(['"]electron['"]\)/);
  assert.doesNotMatch(src, /require\(['"](?:node:)?(?:fs|child_process|net|http|https)['"]\)/);
  assert.match(src, /module\.exports\s*=\s*\{[\s\S]*normVision/);
});

test('侧车 HTTP 契约层不启动进程、不依赖 Electron 或进程监督者', () => {
  const src = read('src/bridge/emerge-client.js');
  assert.doesNotMatch(src, /require\(['"]electron['"]\)/);
  assert.doesNotMatch(src, /child_process/);
  assert.doesNotMatch(src, /emerge-process/);
  assert.match(src, /class EmergeApiClient/);
});

test('侧车进程监督者不理解业务 API，门面不直接操作子进程/网络细节', () => {
  const processSrc = read('src/bridge/emerge-process.js');
  assert.doesNotMatch(processSrc, /\/api\/(?:runs|spaces|collect|vision)/);
  assert.doesNotMatch(processSrc, /require\(['"]electron['"]\)/);
  const facade = read('emerge.js');
  assert.doesNotMatch(facade, /require\(['"](?:node:)?(?:child_process|net)['"]\)/);
  assert.doesNotMatch(facade, /require\(['"]electron['"]\)/);
  assert.match(facade, /require\('\.\/src\/bridge\/emerge-process'\)/);
  assert.match(facade, /require\('\.\/src\/bridge\/emerge-client'\)/);
});

test('main.js 从配置层导入归一化函数，不再内联实现', () => {
  const src = read('main.js');
  assert.match(src, /require\('\.\/src\/config\/normalize'\)/);
  assert.doesNotMatch(src, /function\s+norm(?:Agent|Download|Preview|Vision)\s*\(/);
});
