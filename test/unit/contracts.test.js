'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const ROOT = path.resolve(__dirname, '..', '..');
const read = (rel) => fs.readFileSync(path.join(ROOT, rel), 'utf8');
const { VISION_ENV_MAP, buildSidecarEnv } = require('../../src/bridge/emerge-env');
const { EmergeBridge } = require('../../emerge');

// 已发布的外部契约：19 个 emerge:* IPC、window.api 方法清单、门面 19 业务方法（改这里必须是有意变更并同步文档）
const EXPECTED_EMERGE_IPC = [
  'emerge:collect', 'emerge:state', 'emerge:action', 'emerge:apply', 'emerge:vision',
  'emerge:aiStatus', 'emerge:aiMonitor', 'emerge:aiRuns', 'emerge:aiRun', 'emerge:aiCreate',
  'emerge:aiCancel', 'emerge:aiResume', 'emerge:aiSpaces', 'emerge:aiSpaceCreate',
  'emerge:aiSpaceInput', 'emerge:aiSpaceTakeover', 'emerge:aiSpaceHandback',
  'emerge:aiSpaceActivate', 'emerge:aiSpaceClose',
].sort();

const EXPECTED_API_KEYS = [
  'aiChat', 'aiConfig', 'asrDispose', 'asrDownloadModel', 'asrEnv', 'asrModels', 'asrSave', 'asrStart',
  'asrTranslate', 'cancel', 'downloadUrl', 'emergeAction', 'emergeAiCancel', 'emergeAiCreate',
  'emergeAiMonitor', 'emergeAiResume', 'emergeAiRun', 'emergeAiRuns', 'emergeAiSpaceActivate',
  'emergeAiSpaceClose', 'emergeAiSpaceCreate', 'emergeAiSpaceHandback', 'emergeAiSpaceInput',
  'emergeAiSpaceTakeover', 'emergeAiSpaces', 'emergeAiStatus', 'emergeApply', 'emergeCollect',
  'emergeState', 'emergeVision', 'getConfig', 'getDirs', 'info', 'md5', 'onAsrProgress', 'onAutorun',
  'onLog', 'onModelProgress', 'onOpenFile', 'onPrefillOut', 'onPrefillUrl', 'onProgress',
  'onSelectTool', 'onUpdaterFound', 'onUpdaterState', 'onWbAuto', 'onWbRefresh', 'openDir',
  'openBrowserExe', 'openMedia', 'openPath', 'pathForFile', 'pickDir', 'probe', 'remux', 'resolveUrl', 'reveal', 'run',
  'saveFile', 'saveTo', 'setConfig', 'stat', 'updateYtdlp', 'updaterCancel', 'updaterCheck',
  'updaterDownload', 'updaterInstall', 'updaterOpenRelease', 'updaterState', 'wbAutoDecompose',
  'wbMutate', 'wbOpen', 'wbPick', 'wbPrompt', 'wbRefresh', 'wbState', 'wbStats', 'ytdlpSites',
].sort();

function loadPreloadApi() {
  const code = read('preload.js');
  let api = null;
  const invokeCalls = [];
  const onCalls = [];
  const sandbox = {
    require: (name) => {
      if (name === 'electron') {
        return {
          contextBridge: { exposeInMainWorld: (key, val) => { if (key === 'api') api = val; } },
          ipcRenderer: {
            invoke: (ch, ...args) => { invokeCalls.push({ ch, args }); return Promise.resolve({ ok: true }); },
            on: (ch) => { onCalls.push(ch); },
            removeListener: () => {},
            send: (ch) => { invokeCalls.push({ ch, send: true }); },
          },
          webUtils: { getPathForFile: (f) => (f && f.fakePath) || '' },
        };
      }
      return require(name);
    },
    console,
  };
  vm.runInNewContext(code, sandbox, { filename: 'preload.js' });
  assert.ok(api, 'preload 必须调用 contextBridge.exposeInMainWorld("api", ...)');
  return { api, invokeCalls, onCalls };
}

test('window.api 导出键与函数类型快照不变；pathForFile 走 webUtils.getPathForFile', () => {
  const { api } = loadPreloadApi();
  assert.deepEqual(Object.keys(api).sort(), EXPECTED_API_KEYS);
  for (const [k, v] of Object.entries(api)) assert.equal(typeof v, 'function', k + ' 必须是函数');
  assert.equal(api.pathForFile({ fakePath: 'E:/a.mp4' }), 'E:/a.mp4');
});

test('preload 每个 invoke 通道在 main.js 都有 ipcMain.handle，且两者集合双向一致', () => {
  const mainSrc = read('main.js');
  const mainChannels = new Set([...mainSrc.matchAll(/ipcMain\.handle\(\s*['"]([^'"]+)['"]/g)].map((m) => m[1]));
  const preSrc = read('preload.js');
  const invoked = new Set([...preSrc.matchAll(/ipcRenderer\.invoke\(\s*['"]([^'"]+)['"]/g)].map((m) => m[1]));
  const missingInMain = [...invoked].filter((c) => !mainChannels.has(c));
  const unusedByPreload = [...mainChannels].filter((c) => !invoked.has(c));
  assert.deepEqual(missingInMain, [], 'preload 调用了未注册的 IPC');
  assert.deepEqual(unusedByPreload, [], 'main.js 注册了 preload 未使用的 handle（检查是否遗漏桥接）');
  assert.deepEqual([...invoked].filter((c) => c.startsWith('emerge:')).sort(), EXPECTED_EMERGE_IPC);

  // 动态调用 preload 的每个方法，确认包装方法确实调到它对应的 IPC 通道
  const { api, invokeCalls } = loadPreloadApi();
  for (const k of Object.keys(api)) {
    invokeCalls.length = 0;
    const ret = api[k]({ id: 'probe-id' });
    if (ret && typeof ret.then === 'function') {
      assert.ok(invokeCalls.length === 1, `${k} 应恰好触发一次 ipcRenderer.invoke`);
      assert.ok(mainChannels.has(invokeCalls[0].ch), `${k} 调用的 ${invokeCalls[0].ch} 未注册`);
    }
  }

  // 渲染层订阅的主进程推送通道必须在 main.js 源码中出现（直接 webContents.send 或内部 send() 包装）
  const { onCalls } = loadPreloadApi();
  for (const ch of new Set(onCalls)) {
    assert.ok(mainSrc.includes(`'${ch}'`) || mainSrc.includes(`"${ch}"`), `主进程未见推送通道 ${ch}`);
  }
});

test('EmergeBridge 门面方法与可观测属性面完整，19 个业务方法正确委托给 api 层', async () => {
  const fakeApp = { getPath: () => path.join(ROOT, '_tmp', 'contract-fake') };
  const bridge = new EmergeBridge({ app: fakeApp });
  for (const prop of ['proc', 'baseUrl', 'starting', 'logStream', 'lastLines']) {
    assert.ok(prop in bridge, '门面缺少可观测属性 ' + prop);
  }
  const business = [
    'collectStart', 'collectState', 'collectAction', 'visionStatus', 'saveScreenshot',
    'aiStatus', 'aiMonitor', 'aiRuns', 'aiRun', 'aiCreate', 'aiCancel', 'aiResume',
    'aiSpaces', 'aiSpaceCreate', 'aiSpaceInput', 'aiSpaceTakeover', 'aiSpaceHandback',
    'aiSpaceActivate', 'aiSpaceClose',
  ];
  assert.equal(business.length, 19);

  const delegated = [];
  const fakeApi = new Proxy({}, {
    get: (_t, prop) => async (...args) => { delegated.push({ method: String(prop), args }); return { via: String(prop) }; },
  });
  bridge.api = fakeApi;

  // 按各方法真实签名逐一验证委托目标与参数透传（含默认参数补 '' / {}）
  const cases = [
    ['collectStart', [{ url: 'u', title: 't', viralId: 'v' }], ['collectStart', [{ url: 'u', title: 't', viralId: 'v' }]]],
    ['collectState', ['c 1'], ['collectState', ['c 1']]],
    ['collectAction', ['c1', 'refresh'], ['collectAction', ['c1', 'refresh']]],
    ['visionStatus', [], ['visionStatus', []]],
    ['saveScreenshot', [{ id: 'c1' }, 'd.png'], ['saveScreenshot', [{ id: 'c1' }, 'd.png']]],
    ['aiStatus', [], ['aiStatus', []]],
    ['aiMonitor', [], ['aiMonitor', []]],
    ['aiRuns', [], ['aiRuns', []]],
    ['aiRun', ['r1'], ['aiRun', ['r1']]],
    ['aiCreate', [{ goal: 'g' }], ['aiCreate', [{ goal: 'g' }]]],
    ['aiCancel', ['r1'], ['aiCancel', ['r1']]],
    ['aiResume', ['r1'], ['aiResume', ['r1', '']]],
    ['aiSpaces', [], ['aiSpaces', []]],
    ['aiSpaceCreate', [], ['aiSpaceCreate', [{}]]],
    ['aiSpaceInput', [{ id: 's1', action: 'click' }], ['aiSpaceInput', [{ id: 's1', action: 'click' }]]],
    ['aiSpaceTakeover', ['s1'], ['aiSpaceTakeover', ['s1']]],
    ['aiSpaceHandback', ['s1', '备注'], ['aiSpaceHandback', ['s1', '备注']]],
    ['aiSpaceActivate', ['s1', 'p1'], ['aiSpaceActivate', ['s1', 'p1']]],
    ['aiSpaceClose', ['s1'], ['aiSpaceClose', ['s1']]],
  ];
  assert.deepEqual(cases.map((c) => c[0]).sort(), business.slice().sort());
  for (const [m, callArgs, expected] of cases) {
    delegated.length = 0;
    await bridge[m](...callArgs);
    assert.equal(delegated.length, 1, `${m} 应委托一次`);
    assert.equal(delegated[0].method, expected[0], `${m} 委托目标`);
    assert.deepEqual(delegated[0].args, expected[1], `${m} 参数透传`);
  }
});

test('宿主注入侧车的所有环境变量都被侧车 config.mjs 实际读取，无空挂/错拼键', () => {
  // 通过 pretest 的 verify:emerge 保证，本地镜像 emerge-browser/src/config.mjs 与源仓逐字节一致
  const cfgSrc = read('emerge-browser/src/config.mjs');
  const consumed = new Set([...cfgSrc.matchAll(/\benv\.([A-Z0-9_]+)/g)].map((m) => m[1]));

  const sample = buildSidecarEnv({
    baseEnv: { HTTP_PROXY: 'http://127.0.0.1:7890' },
    port: 12345,
    userDataDir: 'C:/u',
    agent: { maxConcurrent: 3 },
    ai: { baseUrl: 'http://127.0.0.1:9/v1', model: 'm', apiKey: 'k' },
    vision: Object.fromEntries(Object.keys(VISION_ENV_MAP).map((k) => [k, 1])),
  });
  // HOST 显式删除的 LLM_* 若未重新设置则不传；本例 ai 已配齐，LLM_* 均在 sample 中
  for (const key of ['PORT', 'HOST', 'DATA_DIR', 'COLLECT_PROFILE_DIR', 'BROWSER_ENGINE', 'HEADLESS',
    'MUTE_AUDIO', 'MAX_CONCURRENT_RUNS', 'EMERGE_AUTH_TOKEN', 'LOG_LEVEL',
    'LLM_API_KEY', 'LLM_BASE_URL', 'LLM_MODEL', 'LLM_PROVIDER']) {
    assert.ok(key in sample, 'buildSidecarEnv 应输出 ' + key);
  }
  for (const envKey of Object.values(VISION_ENV_MAP)) {
    assert.ok(envKey in sample, 'VISION_ENV_MAP 目标应出现在 env：' + envKey);
  }
  const hostContractKeys = Object.values(VISION_ENV_MAP).concat([
    'PORT', 'HOST', 'DATA_DIR', 'COLLECT_PROFILE_DIR', 'BROWSER_ENGINE', 'HEADLESS',
    'MUTE_AUDIO', 'MAX_CONCURRENT_RUNS', 'EMERGE_AUTH_TOKEN', 'LOG_LEVEL',
    'LLM_API_KEY', 'LLM_BASE_URL', 'LLM_MODEL', 'LLM_PROVIDER',
  ]);
  const ignoredBySidecar = hostContractKeys.filter((k) => !consumed.has(k));
  assert.deepEqual(ignoredBySidecar, [], '以下环境变量宿主传了但侧车 config.mjs 未消费');
});
