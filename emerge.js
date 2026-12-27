'use strict';

/**
 * 涌现浏览器侧车（FrameGlean 内置浏览器采集）
 *
 * - 把 emerge-browser（本仓库外的 涌现浏览器 项目，打包后在 resources/emerge-browser）作为 Node 子进程启动；
 * - 全程无窗口：Playwright 以 headless 启动系统 Chrome/Edge，持久化 Profile 首次扫码登录后复用；
 * - 通过本机 loopback HTTP 调用采集接口（截图/步骤/字段），不向公网暴露；
 * - 退出时连同侧车拉起的 Chrome / llama-server 进程树一起结束。
 */

const { spawn } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const net = require('node:net');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.unref();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => {
      const p = srv.address().port;
      srv.close(() => resolve(p));
    });
  });
}

const VISION_ENV_MAP = {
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
};

class EmergeBridge {
  constructor({ app, getVision, getAi, getAgent, log } = {}) {
    this.app = app;
    this.getVision = getVision || (() => ({}));
    this.getAi = getAi || (() => ({}));
    this.getAgent = getAgent || (() => ({}));
    this.logger = log || (() => {});
    this.proc = null;
    this.baseUrl = null;
    this.starting = null;
    this.logStream = null;
    this.lastLines = [];
  }

  log(line) {
    const s = String(line || '').trimEnd();
    if (!s) return;
    this.lastLines.push(s);
    if (this.lastLines.length > 60) this.lastLines.shift();
    try { if (this.logStream) this.logStream.write(s + '\n'); } catch (_) {}
    try { this.logger(s); } catch (_) {}
  }

  sidecarDir() {
    const candidates = [];
    if (!process.defaultApp) candidates.push(path.join(process.resourcesPath, 'emerge-browser'));
    candidates.push(path.join(__dirname, 'emerge-browser'));
    candidates.push(path.join(__dirname, '..', '涌现', '项目', '涌现浏览器'));
    for (const d of candidates) {
      try { if (d && fs.existsSync(path.join(d, 'src', 'index.mjs'))) return d; } catch (_) {}
    }
    return '';
  }

  async healthy(timeoutMs = 1500) {
    if (!this.baseUrl) return false;
    try {
      const r = await fetch(this.baseUrl + '/healthz', { signal: AbortSignal.timeout(timeoutMs) });
      return r.ok;
    } catch (_) { return false; }
  }

  async ensure() {
    if (await this.healthy(1500)) return this.baseUrl;
    if (this.starting) { await this.starting; return this.baseUrl; }
    // 已有侧车子进程仍存活时，不因单次健康检查超时（高负载常见）而另起第二个侧车导致空间丢失
    if (this.proc && this.proc.exitCode === null) {
      const deadline = Date.now() + 15000;
      while (Date.now() < deadline) {
        await sleep(300);
        if (this.proc && this.proc.exitCode !== null) break;
        if (await this.healthy(1200)) return this.baseUrl;
      }
      if (this.proc && this.proc.exitCode === null) { this.stop(); await sleep(150); }
    }
    this.starting = this._launch().finally(() => { this.starting = null; });
    await this.starting;
    return this.baseUrl;
  }

  async _launch() {
    const dir = this.sidecarDir();
    if (!dir) throw new Error('未找到内置浏览器组件（emerge-browser），请检查安装包或开发目录');
    const entry = path.join(dir, 'src', 'index.mjs');
    const port = await freePort();
    const userData = this.app.getPath('userData');
    try { fs.mkdirSync(userData, { recursive: true }); } catch (_) {}
    const env = {
      ...process.env,
      ELECTRON_RUN_AS_NODE: '1',
      PORT: String(port),
      HOST: '127.0.0.1',
      DATA_DIR: path.join(userData, 'emerge-data'),
      COLLECT_PROFILE_DIR: path.join(userData, 'emerge-profile'),
      BROWSER_ENGINE: 'chromium',
      HEADLESS: 'true',
      // 后台 AI 浏览器强制静音：干活过程零声音，完成提示音由桌面端统一播放
      MUTE_AUDIO: '1',
      MAX_CONCURRENT_RUNS: String(Math.max(1, Math.min(6, Number((this.getAgent() || {}).maxConcurrent) || 3))),
      EMERGE_AUTH_TOKEN: '',
      LOG_LEVEL: 'info',
    };
    delete env.LLM_API_KEY;
    delete env.LLM_BASE_URL;
    delete env.LLM_MODEL;
    delete env.LLM_PROVIDER;
    // AI 模型：沿用 FrameGlean 设置里的 AI 接口（与 AI 拆解共用）；未配置时回退侧车 .env / 离线演示策略
    const ai = this.getAi() || {};
    const aiKey = String(ai.apiKey || '').replace(/[\s\u200b-\u200d\ufeff"'`]/g, '');
    if (ai.baseUrl) env.LLM_BASE_URL = String(ai.baseUrl).trim();
    if (ai.model) env.LLM_MODEL = String(ai.model).trim();
    if (aiKey) env.LLM_API_KEY = aiKey;
    if (ai.baseUrl && ai.model) env.LLM_PROVIDER = 'openai';
    const vision = this.getVision() || {};
    for (const [k, envKey] of Object.entries(VISION_ENV_MAP)) {
      if (vision[k] !== undefined && vision[k] !== null && vision[k] !== '') env[envKey] = String(vision[k]);
    }
    try { this.logStream = fs.createWriteStream(path.join(userData, 'emerge-sidecar.log'), { flags: 'a' }); } catch (_) { this.logStream = null; }
    this.log(`[${new Date().toISOString()}] 启动内置浏览器侧车 ${entry} port=${port} dir=${dir}`);
    const child = spawn(process.execPath, [entry, 'serve'], {
      cwd: dir,
      env,
      windowsHide: true,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    this.proc = child;
    child.stdout.setEncoding('utf8');
    child.stderr.setEncoding('utf8');
    child.stdout.on('data', (d) => { for (const l of d.split(/\r?\n/)) this.log(l); });
    child.stderr.on('data', (d) => { for (const l of d.split(/\r?\n/)) this.log(l); });
    child.on('error', (e) => this.log(`[侧车启动失败] ${e.message}`));
    child.on('exit', (code, signal) => {
      this.log(`[侧车退出] code=${code} signal=${signal}`);
      if (this.proc === child) { this.proc = null; this.baseUrl = null; }
    });

    const deadline = Date.now() + 30000;
    while (Date.now() < deadline) {
      if (child.exitCode !== null) {
        throw new Error('内置浏览器侧车启动失败（退出码 ' + child.exitCode + '）：' + this.lastLines.slice(-5).join(' | ').slice(-400));
      }
      try {
        const r = await fetch(`http://127.0.0.1:${port}/healthz`, { signal: AbortSignal.timeout(1500) });
        if (r.ok) {
          this.baseUrl = `http://127.0.0.1:${port}`;
          this.log(`内置浏览器侧车已就绪：${this.baseUrl}（目录 ${dir}）`);
          return;
        }
      } catch (_) {}
      await sleep(250);
    }
    try { this._killTree(child.pid); } catch (_) {}
    throw new Error('内置浏览器侧车启动超时（30s）：' + this.lastLines.slice(-5).join(' | ').slice(-400));
  }

  _killTree(pid) {
    if (!pid) return;
    try {
      if (process.platform === 'win32') {
        spawn('taskkill', ['/pid', String(pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
      } else {
        try { process.kill(pid, 'SIGTERM'); } catch (_) {}
      }
    } catch (_) {}
  }

  async _request(pathname, { method = 'GET', body, timeoutMs = 30000 } = {}) {
    await this.ensure();
    const r = await fetch(this.baseUrl + pathname, {
      method,
      headers: body !== undefined ? { 'Content-Type': 'application/json' } : undefined,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(timeoutMs),
    });
    const text = await r.text();
    let data = null;
    try { data = text ? JSON.parse(text) : {}; } catch (_) {}
    if (!r.ok) {
      const err = new Error((data && data.error) || `内置浏览器服务返回 HTTP ${r.status}`);
      err.status = r.status;
      throw err;
    }
    return data || {};
  }

  _abs(session) {
    if (!session) return session;
    const shotUrl = session.shotUrl && session.shotUrl.startsWith('/') ? this.baseUrl + session.shotUrl : (session.shotUrl || null);
    return { ...session, shotUrl };
  }

  async collectStart({ url, title = '', viralId = null } = {}) {
    const d = await this._request('/api/collect', { method: 'POST', body: { url, title, viralId }, timeoutMs: 20000 });
    return this._abs(d.session);
  }

  async collectState(id) {
    const d = await this._request('/api/collect/' + encodeURIComponent(id), { timeoutMs: 10000 });
    return this._abs(d.session);
  }

  async collectAction(id, action) {
    if (!['continue', 'refresh', 'cancel'].includes(action)) throw new Error('不支持的采集操作：' + action);
    const d = await this._request(`/api/collect/${encodeURIComponent(id)}/${action}`, { method: 'POST', body: {}, timeoutMs: 20000 });
    return this._abs(d.session);
  }

  async visionStatus() {
    return await this._request('/api/vision/status', { timeoutMs: 8000 });
  }

  async saveScreenshot(session, destFile) {
    if (!session || !session.shotUrl) return null;
    const url = session.shotUrl.startsWith('http') ? session.shotUrl : (this.baseUrl + session.shotUrl);
    const r = await fetch(url, { signal: AbortSignal.timeout(15000) });
    if (!r.ok) return null;
    const buf = Buffer.from(await r.arrayBuffer());
    if (buf.length < 100) return null;
    fs.mkdirSync(path.dirname(destFile), { recursive: true });
    fs.writeFileSync(destFile, buf);
    return destFile;
  }

  /* ---------------- AI 浏览（Spaces / 任务 / 事件流） ---------------- */
  _absUrl(u) {
    if (typeof u !== 'string' || !u) return u;
    return u.startsWith('/') ? this.baseUrl + u : u;
  }

  _absRun(run) {
    if (!run) return run;
    const o = { ...run };
    if (o.screenshot) o.screenshot = this._absUrl(o.screenshot);
    return o;
  }

  _absEvents(events) {
    if (!Array.isArray(events)) return [];
    return events.map((e) => (e && typeof e.url === 'string' && e.url.startsWith('/') ? { ...e, url: this.baseUrl + e.url } : e));
  }

  async aiStatus() {
    const h = await this._request('/healthz', { timeoutMs: 20000 });
    return { ...h, baseUrl: this.baseUrl };
  }

  /** 后台完成提醒监控专用：侧车未启动时直接返回空（不为此把浏览器拉起来） */
  async aiMonitor() {
    if (!this.baseUrl || !(await this.healthy(900))) return { running: false, runs: [], baseUrl: this.baseUrl || '' };
    const d = await this._request('/api/runs', { timeoutMs: 8000 });
    return { running: true, baseUrl: this.baseUrl, runs: (d.runs || []).map((r) => this._absRun(r)) };
  }

  async aiRuns() {
    const d = await this._request('/api/runs', { timeoutMs: 15000 });
    return { runs: (d.runs || []).map((r) => this._absRun(r)) };
  }

  async aiRun(id) {
    const d = await this._request('/api/runs/' + encodeURIComponent(id), { timeoutMs: 15000 });
    return { run: this._absRun(d.run), events: this._absEvents(d.events || []) };
  }

  async aiCreate(payload = {}) {
    const d = await this._request('/api/runs', { method: 'POST', body: payload, timeoutMs: 20000 });
    return { run: this._absRun(d.run) };
  }

  async aiCancel(id) {
    const d = await this._request('/api/runs/' + encodeURIComponent(id) + '/cancel', { method: 'POST', body: {}, timeoutMs: 15000 });
    return { run: this._absRun(d.run), cancelled: !!d.cancelled };
  }

  async aiResume(id, note = '') {
    const d = await this._request('/api/runs/' + encodeURIComponent(id) + '/resume', { method: 'POST', body: { note }, timeoutMs: 20000 });
    return { run: this._absRun(d.run) };
  }

  _spaceWithShot(sp) {
    if (!sp) return sp;
    return { ...sp, shotUrl: this.baseUrl + '/api/spaces/' + encodeURIComponent(sp.id) + '/screenshot' };
  }

  async aiSpaces() {
    const d = await this._request('/api/spaces', { timeoutMs: 15000 });
    return { spaces: (d.spaces || []).map((s) => this._spaceWithShot(s)) };
  }

  async aiSpaceCreate(payload = {}) {
    const d = await this._request('/api/spaces', { method: 'POST', body: payload, timeoutMs: 30000 });
    return { space: this._spaceWithShot(d.space) };
  }

  async aiSpaceInput(payload = {}) {
    const { id, ...rest } = payload || {};
    const d = await this._request('/api/spaces/' + encodeURIComponent(id) + '/input', { method: 'POST', body: rest, timeoutMs: 30000 });
    return { ...d, space: this._spaceWithShot(d.space) };
  }

  async aiSpaceTakeover(id) {
    const d = await this._request('/api/spaces/' + encodeURIComponent(id) + '/takeover', { method: 'POST', body: {}, timeoutMs: 15000 });
    return { ...d, space: this._spaceWithShot(d.space) };
  }

  async aiSpaceHandback(id, note = '') {
    const d = await this._request('/api/spaces/' + encodeURIComponent(id) + '/handback', { method: 'POST', body: { note }, timeoutMs: 20000 });
    return { ...d, space: this._spaceWithShot(d.space) };
  }

  async aiSpaceActivate(id, label) {
    const d = await this._request('/api/spaces/' + encodeURIComponent(id) + '/activate', { method: 'POST', body: { label }, timeoutMs: 15000 });
    return { ok: !!d.ok, space: this._spaceWithShot(d.space) };
  }

  async aiSpaceClose(id) {
    const d = await this._request('/api/spaces/' + encodeURIComponent(id), { method: 'DELETE', timeoutMs: 15000 });
    return { ok: !!d.ok, closed: !!d.closed };
  }

  /** AI 模型 / 视觉模型设置变化后：侧车空闲时重启（下次调用自动用新配置拉起）；有任务在跑则不动 */
  async restartIfIdle() {
    if (!this.proc && !this.baseUrl) return false;
    let busy = false;
    try {
      const h = await this.aiStatus();
      busy = (h.activeRuns || 0) > 0 || (h.queuedRuns || 0) > 0;
    } catch (_) { /* 健康检查失败也允许重启 */ }
    if (busy) return false;
    this.stop();
    await sleep(150);
    return true;
  }

  stop() {
    const child = this.proc;
    this.proc = null;
    this.baseUrl = null;
    if (child && child.pid) {
      try { this._killTree(child.pid); } catch (_) {}
    }
    try { this.logStream?.end(); } catch (_) {}
    this.logStream = null;
  }
}

module.exports = { EmergeBridge };
