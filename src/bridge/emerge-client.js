'use strict';

/**
 * 涌现浏览器侧车的 HTTP 契约适配器。
 *
 * - 只负责请求/响应、路径编码和侧车相对地址 → 宿主机可访问绝对地址的转换；
 * - 通过注入的 request / getBaseUrl / healthy 与进程监督者解耦，可用假实现单测；
 * - 本文件不启动子进程，也不读 Electron API。
 */

const fs = require('node:fs');
const path = require('node:path');

function absUrl(baseUrl, value) {
  if (typeof value !== 'string' || !value) return value;
  return value.startsWith('/') ? baseUrl + value : value;
}

function absSession(baseUrl, session) {
  if (!session) return session;
  return { ...session, shotUrl: absUrl(baseUrl, session.shotUrl || null) };
}

function absRun(baseUrl, run) {
  if (!run) return run;
  const o = { ...run };
  if (o.screenshot) o.screenshot = absUrl(baseUrl, o.screenshot);
  return o;
}

function absEvents(baseUrl, events) {
  if (!Array.isArray(events)) return [];
  return events.map((e) => (e && typeof e.url === 'string' && e.url.startsWith('/') ? { ...e, url: baseUrl + e.url } : e));
}

function spaceWithShot(baseUrl, space) {
  if (!space) return space;
  return { ...space, shotUrl: baseUrl + '/api/spaces/' + encodeURIComponent(space.id) + '/screenshot' };
}

function sidecarError(status, data) {
  const err = new Error((data && data.error) || `内置浏览器服务返回 HTTP ${status}`);
  err.status = status;
  return err;
}

async function fetchSidecarJson(fetchImpl, baseUrl, pathname, { method = 'GET', body, timeoutMs = 30000 } = {}) {
  const r = await fetchImpl(baseUrl + pathname, {
    method,
    headers: body !== undefined ? { 'Content-Type': 'application/json' } : undefined,
    body: body !== undefined ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(timeoutMs),
  });
  const text = await r.text();
  let data = null;
  try { data = text ? JSON.parse(text) : {}; } catch (_) {}
  if (!r.ok) throw sidecarError(r.status, data);
  return data || {};
}

class EmergeApiClient {
  /**
   * @param {object} deps
   * @param {(pathname: string, opts?: object) => Promise<any>} deps.request 已包含 ensure 的 JSON 请求
   * @param {() => string|null} deps.getBaseUrl
   * @param {(timeoutMs?: number) => Promise<boolean>} deps.healthy
   * @param {(ms: number) => Promise<void>} [deps.sleep]
   * @param {typeof fs} [deps.fsImpl]
   * @param {typeof fetch} [deps.fetchImpl]
   */
  constructor({ request, getBaseUrl, healthy, sleep, fsImpl = fs, fetchImpl = fetch }) {
    this.request = request;
    this.getBaseUrl = getBaseUrl;
    this.healthy = healthy;
    this.sleep = sleep || ((ms) => new Promise((r) => setTimeout(r, ms)));
    this.fs = fsImpl;
    this.fetchImpl = fetchImpl;
  }

  baseUrl() { return this.getBaseUrl() || ''; }

  /* ---------------- 采集 ---------------- */
  async collectStart({ url, title = '', viralId = null } = {}) {
    const d = await this.request('/api/collect', { method: 'POST', body: { url, title, viralId }, timeoutMs: 20000 });
    return absSession(this.baseUrl(), d.session);
  }

  async collectState(id) {
    const d = await this.request('/api/collect/' + encodeURIComponent(id), { timeoutMs: 10000 });
    return absSession(this.baseUrl(), d.session);
  }

  async collectAction(id, action) {
    if (!['continue', 'refresh', 'cancel'].includes(action)) throw new Error('不支持的采集操作：' + action);
    const d = await this.request(`/api/collect/${encodeURIComponent(id)}/${action}`, { method: 'POST', body: {}, timeoutMs: 20000 });
    return absSession(this.baseUrl(), d.session);
  }

  async visionStatus() {
    return await this.request('/api/vision/status', { timeoutMs: 8000 });
  }

  async saveScreenshot(session, destFile) {
    if (!session || !session.shotUrl) return null;
    const url = session.shotUrl.startsWith('http') ? session.shotUrl : (this.baseUrl() + session.shotUrl);
    const r = await this.fetchImpl(url, { signal: AbortSignal.timeout(15000) });
    if (!r.ok) return null;
    const buf = Buffer.from(await r.arrayBuffer());
    if (buf.length < 100) return null;
    this.fs.mkdirSync(path.dirname(destFile), { recursive: true });
    this.fs.writeFileSync(destFile, buf);
    return destFile;
  }

  /* ---------------- AI 浏览（Spaces / 任务 / 事件流） ---------------- */
  absRun(run) { return absRun(this.baseUrl(), run); }
  absEvents(events) { return absEvents(this.baseUrl(), events); }
  spaceWithShot(space) { return spaceWithShot(this.baseUrl(), space); }

  async aiStatus() {
    const h = await this.request('/healthz', { timeoutMs: 20000 });
    return { ...h, baseUrl: this.getBaseUrl() };
  }

  /** 后台完成提醒监控专用：侧车未启动时直接返回空（不为此把浏览器拉起来） */
  async aiMonitor() {
    if (!this.getBaseUrl() || !(await this.healthy(900))) return { running: false, runs: [], baseUrl: this.getBaseUrl() || '' };
    const d = await this.request('/api/runs', { timeoutMs: 8000 });
    return { running: true, baseUrl: this.getBaseUrl(), runs: (d.runs || []).map((r) => absRun(this.baseUrl(), r)) };
  }

  async aiRuns() {
    const d = await this.request('/api/runs', { timeoutMs: 15000 });
    return { runs: (d.runs || []).map((r) => absRun(this.baseUrl(), r)) };
  }

  async aiRun(id) {
    const d = await this.request('/api/runs/' + encodeURIComponent(id), { timeoutMs: 15000 });
    return { run: absRun(this.baseUrl(), d.run), events: absEvents(this.baseUrl(), d.events || []) };
  }

  async aiCreate(payload = {}) {
    const d = await this.request('/api/runs', { method: 'POST', body: payload, timeoutMs: 20000 });
    return { run: absRun(this.baseUrl(), d.run) };
  }

  async aiCancel(id) {
    const d = await this.request('/api/runs/' + encodeURIComponent(id) + '/cancel', { method: 'POST', body: {}, timeoutMs: 15000 });
    return { run: absRun(this.baseUrl(), d.run), cancelled: !!d.cancelled };
  }

  async aiResume(id, note = '') {
    const d = await this.request('/api/runs/' + encodeURIComponent(id) + '/resume', { method: 'POST', body: { note }, timeoutMs: 20000 });
    return { run: absRun(this.baseUrl(), d.run) };
  }

  async aiSpaces() {
    const d = await this.request('/api/spaces', { timeoutMs: 15000 });
    return { spaces: (d.spaces || []).map((s) => spaceWithShot(this.baseUrl(), s)) };
  }

  async aiSpaceCreate(payload = {}) {
    const d = await this.request('/api/spaces', { method: 'POST', body: payload, timeoutMs: 30000 });
    return { space: spaceWithShot(this.baseUrl(), d.space) };
  }

  async aiSpaceInput(payload = {}) {
    const { id, ...rest } = payload || {};
    const d = await this.request('/api/spaces/' + encodeURIComponent(id) + '/input', { method: 'POST', body: rest, timeoutMs: 30000 });
    return { ...d, space: spaceWithShot(this.baseUrl(), d.space) };
  }

  async aiSpaceTakeover(id) {
    const d = await this.request('/api/spaces/' + encodeURIComponent(id) + '/takeover', { method: 'POST', body: {}, timeoutMs: 15000 });
    return { ...d, space: spaceWithShot(this.baseUrl(), d.space) };
  }

  async aiSpaceHandback(id, note = '') {
    const d = await this.request('/api/spaces/' + encodeURIComponent(id) + '/handback', { method: 'POST', body: { note }, timeoutMs: 20000 });
    return { ...d, space: spaceWithShot(this.baseUrl(), d.space) };
  }

  async aiSpaceActivate(id, label) {
    const d = await this.request('/api/spaces/' + encodeURIComponent(id) + '/activate', { method: 'POST', body: { label }, timeoutMs: 15000 });
    return { ok: !!d.ok, space: spaceWithShot(this.baseUrl(), d.space) };
  }

  async aiSpaceClose(id) {
    const d = await this.request('/api/spaces/' + encodeURIComponent(id), { method: 'DELETE', timeoutMs: 15000 });
    return { ok: !!d.ok, closed: !!d.closed };
  }

  /** AI 模型 / 视觉模型设置变化后：在 allowed() 为真时等待 150ms 返回，由监督者决定是否停止 */
  async pauseBeforeRestart() {
    await this.sleep(150);
  }
}

module.exports = {
  EmergeApiClient,
  fetchSidecarJson,
  sidecarError,
  absUrl,
  absSession,
  absRun,
  absEvents,
  spaceWithShot,
};
