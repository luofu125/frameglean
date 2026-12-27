'use strict';

/**
 * 内置浏览器懒启动与报错摘要回归测试（针对「未找到浏览器 → 侧车退出码 1 → 界面只剩 npx playwright install 框线」问题）：
 * 1) summarizeSidecarLines 纯函数：去框线、前置中文缺浏览器解释、保留查找路径、不截断根因；
 * 2) 真实拉起包内同源侧车子进程，把 CHROME_PATH 指向一个存在但不可执行的假 chrome.exe：
 *    - 侧车 HTTP 服务必须正常启动并通过 /healthz（懒启动不杀进程）；
 *    - POST /api/spaces 触发浏览器拉起失败时返回可读 JSON 错误，且失败后 /healthz 依然正常。
 */

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { freePort, summarizeSidecarLines } = require('../../src/bridge/emerge-process');

const ROOT = path.resolve(__dirname, '..', '..');
const SIDECAR_ENTRY = path.join(ROOT, 'emerge-browser', 'src', 'index.mjs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

test('summarizeSidecarLines：过滤 Playwright 框线碎片，输出清晰中文根因与查找路径', () => {
  const lines = [
    '│  控制台      http://127.0.0.1:1234',
    '└─────────────────────────────────────────────────────────────',
    '启动失败：browserType.launch: Executable doesn\'t exist at C:\\Users\\a\\AppData\\Local\\ms-playwright\\chromium_headless_shell-1260\\chrome-headless-shell-win64\\chrome-headless-shell.exe',
    '╔════════════════════════════════════════════════════════════╗',
    '║ Looks like Playwright was just installed or updated.       ║',
    '║     npx playwright install                                 ║',
    '║ <3 Playwright Team                                         ║',
    '╚════════════════════════════════════════════════════════════╝',
    '[侧车退出] code=1 signal=null',
  ];
  const s = summarizeSidecarLines(lines);
  assert.ok(s.startsWith('未找到浏览器程序'), s);
  assert.ok(s.includes('playwright-core'), s);
  assert.ok(s.includes('chrome-headless-shell.exe'), s);
  assert.ok(s.includes('启动失败'), s);
  assert.ok(!s.includes('╔') && !s.includes('═') && !s.includes('<3 Playwright Team'), s);

  // 普通启动报错也应保留前面的「启动失败：」根因，不被后面 5 行日志截尾丢掉
  const ordinary = summarizeSidecarLines([
    '启动失败：HTTP 服务监听 127.0.0.1:1 失败：EADDRINUSE',
    '一些后续信息1', '一些后续信息2', '一些后续信息3', '一些后续信息4', '一些后续信息5',
  ]);
  assert.ok(ordinary.includes('EADDRINUSE'), ordinary);
});

test('真实侧车：浏览器路径损坏时不影响懒启动与健康接口，建空间失败也不退出侧车', async (t) => {
  if (!fs.existsSync(SIDECAR_ENTRY)) t.skip('尚未同步 emerge-browser 镜像');

  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'fg-lazy-live-'));
  const fakeChrome = path.join(tmp, 'chrome.exe');
  // 存在（过 existsSync）但不是有效可执行程序，让 chromium.launch 必然失败
  fs.writeFileSync(fakeChrome, 'this is not a real executable\n');

  const port = await freePort();
  const env = { ...process.env };
  delete env.LLM_API_KEY;
  delete env.LLM_BASE_URL;
  delete env.LLM_MODEL;
  Object.assign(env, {
    PORT: String(port),
    HOST: '127.0.0.1',
    DATA_DIR: path.join(tmp, 'data'),
    COLLECT_PROFILE_DIR: path.join(tmp, 'profile'),
    BROWSER_ENGINE: 'chromium',
    HEADLESS: 'true',
    VISION_AUTOSTART: 'false',
    CHROME_PATH: fakeChrome,
  });

  const child = spawn(process.execPath, [SIDECAR_ENTRY, 'serve'], {
    cwd: path.dirname(path.dirname(SIDECAR_ENTRY)),
    env,
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
  });
  let logs = '';
  child.stdout.on('data', (d) => { logs += d.toString('utf8'); });
  child.stderr.on('data', (d) => { logs += d.toString('utf8'); });

  t.after(async () => {
    try { child.kill('SIGKILL'); } catch (_) {}
    await sleep(150);
    fs.rmSync(tmp, { recursive: true, force: true });
  });

  const base = `http://127.0.0.1:${port}`;
  // 1) 浏览器不可执行的情况下，侧车依然应健康上线
  let healthy = false;
  const deadline = Date.now() + 20000;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) assert.fail(`侧车在浏览器损坏环境下提前退出 code=${child.exitCode}，日志：\n${logs}`);
    try {
      const r = await fetch(base + '/healthz', { signal: AbortSignal.timeout(1000) });
      if (r.ok) { healthy = true; break; }
    } catch (_) {}
    await sleep(200);
  }
  assert.ok(healthy, '懒启动下侧车应正常提供 /healthz，日志：\n' + logs);

  // 2) 浏览器未拉起时空间列表接口也应正常返回空列表（不红屏）
  const listRes = await fetch(base + '/api/spaces');
  assert.equal(listRes.status, 200);

  // 3) 真正创建空间触发浏览器拉起失败：返回 JSON 错误，且侧车进程不退出
  const createRes = await fetch(base + '/api/spaces', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'probe-broken-browser' }),
  });
  assert.ok(createRes.status >= 400, `期望浏览器拉起失败返回 4xx/5xx，实得 ${createRes.status}`);
  const errBody = await createRes.json();
  assert.ok(errBody && typeof errBody.error === 'string' && errBody.error.length > 5, JSON.stringify(errBody));
  assert.ok(/浏览器|launch|Executable/i.test(errBody.error), errBody.error);

  // 4) 失败后侧车仍健康存活
  const after = await fetch(base + '/healthz');
  assert.equal(after.status, 200);
  const healthJson = await after.json();
  assert.equal(healthJson.ok, true);
  assert.equal(child.exitCode, null, '浏览器拉起失败绝不能导致侧车进程退出');
});
