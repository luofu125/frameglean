'use strict';

/**
 * 实时跨项目契约测试：用真实 EmergeBridge 拉起本地镜像 emerge-browser 侧车子进程，
 * 通过 buildSidecarEnv 注入环境变量，验证 HTTP 路径/响应信封/错误状态码/URL 绝对化/截图落盘与进程树退出。
 * 全程 loopback 随机端口 + 临时目录，vision.autostart=false（不拉本地大模型），AI 走离线 demo 策略（不调公网模型）。
 */

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { EmergeBridge } = require('../../emerge');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitFor(fn, timeoutMs, label) {
  const deadline = Date.now() + timeoutMs;
  let lastErr;
  while (Date.now() < deadline) {
    try {
      const v = await fn();
      if (v) return v;
    } catch (e) { lastErr = e; }
    await sleep(400);
  }
  throw new Error(`等待超时：${label}${lastErr ? ' — ' + lastErr.message : ''}`);
}

const isPidAlive = (pid) => {
  try { process.kill(pid, 0); return true; } catch (_) { return false; }
};

test('实时侧车契约：进程单例、AI/空间/采集响应信封、400/404 错误透传、截图落盘与 stop 进程树清理', { timeout: 150000 }, async (t) => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'fg-live-contract-'));
  const userData = path.join(root, 'userData');
  fs.mkdirSync(userData, { recursive: true });

  const fixtureHtml = `<!doctype html><html><head><meta charset="utf-8"><title>契约测试商品 - 抖音</title></head>
  <body><div data-e2e="video-desc">契约测试文案 #测试</div>
  <div data-e2e="video-author-name">契约作者</div>
  <div data-e2e="like-count">321</div></body></html>`;
  const fixture = http.createServer((req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    res.end(fixtureHtml);
  });
  await new Promise((r) => fixture.listen(0, '127.0.0.1', r));
  const fixtureUrl = `http://127.0.0.1:${fixture.address().port}/video/contract`;

  const bridge = new EmergeBridge({
    app: { getPath: (k) => (k === 'userData' ? userData : root), isPackaged: false },
    getVision: () => ({ autostart: false, timeoutMs: 15000 }),
    getAi: () => ({}), // 无 LLM_* → 离线 demo 策略
    getAgent: () => ({ maxConcurrent: 2 }),
  });

  t.after(async () => {
    try { bridge.stop(); } catch (_) {}
    try { fixture.closeAllConnections?.(); fixture.close(); } catch (_) {}
    await sleep(500);
    try { fs.rmSync(root, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 }); } catch (_) {}
  });

  assert.equal(bridge.baseUrl, null);
  assert.equal(await bridge.healthy(), false);

  // 并发 ensure 不双开
  const baseUrls = await Promise.all([bridge.ensure(), bridge.ensure(), bridge.ensure()]);
  const firstPid = bridge.proc.pid;
  assert.ok(firstPid > 0);
  assert.equal(new Set(baseUrls).size, 1);
  assert.equal(bridge.proc.pid, firstPid);
  assert.match(baseUrls[0], /^http:\/\/127\.0\.0\.1:\d+$/);

  const h = await bridge.aiStatus();
  assert.equal(h.ok, true);
  assert.equal(h.provider, 'demo');
  assert.equal(typeof h.activeRuns, 'number');
  assert.equal(typeof h.queuedRuns, 'number');
  assert.equal(h.baseUrl, bridge.baseUrl);

  // vision.autostart=false 经环境变量真实传到侧车
  const vs = await bridge.visionStatus();
  assert.equal(vs.autoStart, false);
  assert.equal(vs.ready, false);

  // Spaces 全链路信封
  assert.deepEqual(await bridge.aiSpaces(), { spaces: [] });
  const created = await bridge.aiSpaceCreate({ name: '契约窗口', url: fixtureUrl });
  const sp = created.space;
  assert.ok(sp && sp.id, 'aiSpaceCreate 应返回 space');
  assert.equal(sp.ownership, 'user');
  assert.ok(sp.shotUrl.startsWith(bridge.baseUrl + '/api/spaces/'));

  const inRes = await bridge.aiSpaceInput({ id: sp.id, action: 'type', text: '中文契约' });
  assert.equal(inRes.ok, true);
  assert.equal(inRes.action, 'type');
  assert.ok(inRes.space && inRes.space.id === sp.id, 'input 响应必须携带 space 供宿主刷新');

  const actRes = await bridge.aiSpaceActivate(sp.id, sp.activeLabel || 'p1');
  assert.equal(actRes.ok, true);
  assert.equal(actRes.space.id, sp.id);

  const shotResp = await fetch((await bridge.aiSpaces()).spaces.find((s) => s.id === sp.id).shotUrl);
  assert.equal(shotResp.status, 200);
  assert.match(shotResp.headers.get('content-type') || '', /image\/jpeg/);
  assert.ok((await shotResp.arrayBuffer()).byteLength > 1000);

  const tk = await bridge.aiSpaceTakeover(sp.id);
  assert.equal(tk.ok, true);
  assert.equal(tk.space.id, sp.id);
  const hb = await bridge.aiSpaceHandback(sp.id, '测试交还');
  assert.equal(hb.space.id, sp.id);
  assert.equal(typeof hb.resumed, 'boolean');

  // HttpError 状态码与消息透传：400 非法输入动作、404 不存在空间
  await assert.rejects(
    () => bridge.aiSpaceInput({ id: sp.id, action: 'bad-action' }),
    (e) => e.status === 400 && /不支持的输入操作/.test(e.message),
  );
  await assert.rejects(() => bridge.aiSpaceClose('space_not_exist'), (e) => e.status === 404);

  const closed = await bridge.aiSpaceClose(sp.id);
  assert.deepEqual(closed, { ok: true, closed: true });

  // AI 任务信封（demo 离线策略真实跑浏览器）
  const goal = '打开演示站点，搜索「无线耳机」，进入商品详情页，告诉我商品名称和价格';
  const { run } = await bridge.aiCreate({ goal, provider: 'demo', max_steps: 10, keep_open: false });
  assert.ok(run && run.id);
  assert.match(run.screenshot || '', /^$|^http/);
  const finished = await waitFor(async () => {
    const r = await bridge.aiRun(run.id);
    assert.ok(Array.isArray(r.events));
    assert.ok(r.run.id === run.id);
    return ['succeeded', 'failed', 'cancelled'].includes(r.run.status) ? r.run : null;
  }, 60000, 'AI demo run 完成');
  assert.equal(finished.status, 'succeeded', finished.error || 'demo run 应成功');
  if (finished.screenshot) assert.ok(finished.screenshot.startsWith(bridge.baseUrl));
  const runs = await bridge.aiRuns();
  assert.ok(Array.isArray(runs.runs) && runs.runs.some((r) => r.id === run.id));
  const mon = await bridge.aiMonitor();
  assert.equal(mon.running, true);
  assert.ok(Array.isArray(mon.runs));
  const cancelEnv = await bridge.aiCancel(run.id);
  assert.ok('cancelled' in cancelEnv && cancelEnv.run && cancelEnv.run.id === run.id);

  // 采集信封 + shotUrl 绝对化 + 截图落盘（DOM 兜底路径，关闭视觉模型）
  const cs = await bridge.collectStart({ url: fixtureUrl, title: '契约标题', viralId: 'vt_c' });
  assert.ok(cs && cs.id);
  assert.ok(cs.shotUrl === null || cs.shotUrl.startsWith(bridge.baseUrl), '首帧截图前 shotUrl 允许为 null');
  const cd = await waitFor(async () => {
    const s = await bridge.collectState(cs.id);
    return s.status === 'done' ? s : null;
  }, 60000, '采集会话完成');
  assert.equal(cd.status, 'done');
  assert.ok(typeof cd.shotUrl === 'string' && cd.shotUrl.startsWith(bridge.baseUrl + '/api/collect/'), 'done 后 shotUrl 应为绝对 URL');
  const afterCancel = await bridge.collectAction(cd.id, 'cancel');
  assert.ok(afterCancel && afterCancel.id === cd.id, 'collectAction 直接返回 session');
  assert.ok(afterCancel.shotUrl.startsWith(bridge.baseUrl));
  await assert.rejects(() => bridge.collectAction(cd.id, 'unknown'), /不支持的采集操作/);

  const shotDest = path.join(root, 'shots', 'collect.png');
  const savedPath = await bridge.saveScreenshot(cd, shotDest);
  assert.equal(savedPath, shotDest);
  const buf = fs.readFileSync(shotDest);
  assert.ok(buf.length >= 100);
  assert.equal(buf.subarray(1, 4).toString('ascii'), 'PNG');

  // 显式停止侧车：HTTP 端口关闭且子进程退出，日志文件留档
  const urlBefore = bridge.baseUrl;
  const childRef = bridge.proc;
  bridge.stop();
  await waitFor(() => {
    if (!isPidAlive(childRef.pid)) return true;
    return childRef.exitCode !== null || childRef.signalCode !== null;
  }, 20000, '侧车子进程退出');
  assert.equal(isPidAlive(childRef.pid), false, 'taskkill 后进程 PID 不应残留');
  await assert.rejects(() => fetch(urlBefore + '/healthz', { signal: AbortSignal.timeout(1500) }));

  const logFile = path.join(userData, 'emerge-sidecar.log');
  assert.ok(fs.existsSync(logFile) && fs.statSync(logFile).size > 0, 'emerge-sidecar.log 应写入日志');
});
