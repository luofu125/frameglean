'use strict';

/**
 * 涌现浏览器侧车的进程监督者：定位目录、拉起子进程、健康检查、超时/退出清理。
 * 只关心“进程活着且可访问”，不关心任何 HTTP API 业务语义（那是 emerge-client 的职责）。
 */

const { spawn } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const net = require('node:net');
const { buildSidecarEnv, resolveSidecarDir } = require('./emerge-env');

const APP_ROOT = path.resolve(__dirname, '..', '..');
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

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

class SidecarProcess {
  constructor({
    app,
    getVision,
    getAi,
    getAgent,
    log,
    spawnImpl = spawn,
    fetchImpl = fetch,
    fsImpl = fs,
    sleepImpl = sleep,
    freePortImpl = freePort,
    existsSync = fs.existsSync,
    appRoot = APP_ROOT,
  } = {}) {
    this.app = app;
    this.getVision = getVision || (() => ({}));
    this.getAi = getAi || (() => ({}));
    this.getAgent = getAgent || (() => ({}));
    this.logger = log || (() => {});
    this.spawnImpl = spawnImpl;
    this.fetchImpl = fetchImpl;
    this.fs = fsImpl;
    this.sleep = sleepImpl;
    this.freePort = freePortImpl;
    this.existsSync = existsSync;
    this.appRoot = appRoot;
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
    return resolveSidecarDir({
      appRoot: this.appRoot,
      exists: (file) => this.existsSync(file),
    });
  }

  async healthy(timeoutMs = 1500) {
    if (!this.baseUrl) return false;
    try {
      const r = await this.fetchImpl(this.baseUrl + '/healthz', { signal: AbortSignal.timeout(timeoutMs) });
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
        await this.sleep(300);
        if (this.proc && this.proc.exitCode !== null) break;
        if (await this.healthy(1200)) return this.baseUrl;
      }
      if (this.proc && this.proc.exitCode === null) { this.stop(); await this.sleep(150); }
    }
    this.starting = this._launch().finally(() => { this.starting = null; });
    await this.starting;
    return this.baseUrl;
  }

  async _launch() {
    const dir = this.sidecarDir();
    if (!dir) throw new Error('未找到内置浏览器组件（emerge-browser），请检查安装包或开发目录');
    const entry = path.join(dir, 'src', 'index.mjs');
    const port = await this.freePort();
    const userData = this.app.getPath('userData');
    try { this.fs.mkdirSync(userData, { recursive: true }); } catch (_) {}
    const env = buildSidecarEnv({
      baseEnv: process.env,
      port,
      userDataDir: userData,
      agent: this.getAgent() || {},
      ai: this.getAi() || {},
      vision: this.getVision() || {},
    });
    try { this.logStream = this.fs.createWriteStream(path.join(userData, 'emerge-sidecar.log'), { flags: 'a' }); } catch (_) { this.logStream = null; }
    this.log(`[${new Date().toISOString()}] 启动内置浏览器侧车 ${entry} port=${port} dir=${dir}`);
    const child = this.spawnImpl(process.execPath, [entry, 'serve'], {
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
        const r = await this.fetchImpl(`http://127.0.0.1:${port}/healthz`, { signal: AbortSignal.timeout(1500) });
        if (r.ok) {
          this.baseUrl = `http://127.0.0.1:${port}`;
          this.log(`内置浏览器侧车已就绪：${this.baseUrl}（目录 ${dir}）`);
          return;
        }
      } catch (_) {}
      await this.sleep(250);
    }
    try { this._killTree(child.pid); } catch (_) {}
    throw new Error('内置浏览器侧车启动超时（30s）：' + this.lastLines.slice(-5).join(' | ').slice(-400));
  }

  _killTree(pid) {
    if (!pid) return;
    try {
      if (process.platform === 'win32') {
        this.spawnImpl('taskkill', ['/pid', String(pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
      } else {
        try { process.kill(pid, 'SIGTERM'); } catch (_) {}
      }
    } catch (_) {}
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

module.exports = { SidecarProcess, freePort, APP_ROOT };
