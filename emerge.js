'use strict';

/**
 * 涌现浏览器侧车（FrameGlean 内置浏览器采集）—— 门面（Facade）
 *
 * 分层后的职责：
 *   - this.supervisor (src/bridge/emerge-process.js)：定位目录、拉起子进程、健康检查、退出清理；
 *   - this.api        (src/bridge/emerge-client.js) ：侧车 HTTP 契约、路径编码、绝对地址转换；
 *   - 本文件只做组合、日志与兼容门面，保持原有 public API，main.js 与 preload 无感。
 *
 * 约束：
 *   - 侧车 loopback HTTP 只绑定 127.0.0.1；宿主不向公网暴露；
 *   - 退出时连同侧车拉起的 Chrome / llama-server 进程树一起结束；
 *   - 原有环境变量契约由 src/bridge/emerge-env.js 统一生成，可单测。
 */

const { SidecarProcess, APP_ROOT } = require('./src/bridge/emerge-process');
const { EmergeApiClient, fetchSidecarJson } = require('./src/bridge/emerge-client');

class EmergeBridge {
  constructor({ app, getVision, getAi, getAgent, log } = {}) {
    this.app = app;
    this.getVision = getVision || (() => ({}));
    this.getAi = getAi || (() => ({}));
    this.getAgent = getAgent || (() => ({}));
    this.logger = log || (() => {});
    this.supervisor = new SidecarProcess({
      app,
      getVision: this.getVision,
      getAi: this.getAi,
      getAgent: this.getAgent,
      log: (line) => this.logger(line),
      appRoot: APP_ROOT,
    });
    this.api = new EmergeApiClient({
      request: (pathname, opts) => this._request(pathname, opts),
      getBaseUrl: () => this.supervisor.baseUrl,
      healthy: (timeoutMs) => this.healthy(timeoutMs),
      sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
    });
  }

  /* ---------------- 可观测属性（保持旧字段可读） ---------------- */
  get proc() { return this.supervisor.proc; }
  get baseUrl() { return this.supervisor.baseUrl; }
  get starting() { return this.supervisor.starting; }
  get logStream() { return this.supervisor.logStream; }
  get lastLines() { return this.supervisor.lastLines; }

  log(line) { this.supervisor.log(line); }
  sidecarDir() { return this.supervisor.sidecarDir(); }
  healthy(timeoutMs = 1500) { return this.supervisor.healthy(timeoutMs); }
  ensure() { return this.supervisor.ensure(); }

  async _request(pathname, { method = 'GET', body, timeoutMs = 30000 } = {}) {
    await this.ensure();
    return fetchSidecarJson(fetch, this.baseUrl, pathname, { method, body, timeoutMs });
  }

  /* ---------------- 采集 ---------------- */
  collectStart(payload) { return this.api.collectStart(payload); }
  collectState(id) { return this.api.collectState(id); }
  collectAction(id, action) { return this.api.collectAction(id, action); }
  visionStatus() { return this.api.visionStatus(); }
  saveScreenshot(session, destFile) { return this.api.saveScreenshot(session, destFile); }

  /* ---------------- AI 浏览 ---------------- */
  aiStatus() { return this.api.aiStatus(); }
  aiMonitor() { return this.api.aiMonitor(); }
  aiRuns() { return this.api.aiRuns(); }
  aiRun(id) { return this.api.aiRun(id); }
  aiCreate(payload) { return this.api.aiCreate(payload); }
  aiCancel(id) { return this.api.aiCancel(id); }
  aiResume(id, note = '') { return this.api.aiResume(id, note || ''); }
  aiSpaces() { return this.api.aiSpaces(); }
  aiSpaceCreate(payload) { return this.api.aiSpaceCreate(payload || {}); }
  aiSpaceInput(payload) { return this.api.aiSpaceInput(payload || {}); }
  aiSpaceTakeover(id) { return this.api.aiSpaceTakeover(id); }
  aiSpaceHandback(id, note = '') { return this.api.aiSpaceHandback(id, note || ''); }
  aiSpaceActivate(id, label) { return this.api.aiSpaceActivate(id, label); }
  aiSpaceClose(id) { return this.api.aiSpaceClose(id); }

  /** AI 模型 / 视觉模型设置变化后：侧车空闲时重启（下次调用自动用新配置拉起）；有任务在跑则不动 */
  async restartIfIdle() {
    const { proc, baseUrl } = this.supervisor;
    if (!proc && !baseUrl) return false;
    let busy = false;
    try {
      const h = await this.aiStatus();
      busy = (h.activeRuns || 0) > 0 || (h.queuedRuns || 0) > 0;
    } catch (_) { /* 健康检查失败也允许重启 */ }
    if (busy) return false;
    this.stop();
    await new Promise((r) => setTimeout(r, 150));
    return true;
  }

  stop() { this.supervisor.stop(); }
}

module.exports = { EmergeBridge };
