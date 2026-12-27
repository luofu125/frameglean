'use strict';

/* ==================================================================
 * 全局 Agent 中枢（agent-hub.js）
 * 面向重度 Agent 用户的常驻层，不随工具页切换而销毁：
 *  1) 后台监控：离开 AI 工作台后依然跟踪每个任务的终态（完成/失败/取消）；
 *     完成只提醒一次（notified 去重 + localStorage 持久化防重启重响）。
 *  2) 提示音：后台 AI 干活全程无声（侧车 Chrome 已 --mute-audio）；
 *     完成时播放自制 WAV（Web Audio API，GainNode 控制音量，合成兜底）；
 *     可选「仅后台时响」「失败也提示」「Windows 系统通知（silent 不重复响系统声）」。
 *  3) ego(lite) 顶部按钮：窗口/空间切换器（我的工具台 / 我的窗口 / 各 AI 空间实时缩略图与状态）。
 *  4) 悬浮状态胶囊与完成卡片：非模态、不打断你手头的操作，可一键跳转现场。
 * ================================================================== */

(function () {
  const ACTIVE_SET = new Set(['queued', 'running', 'waiting_user']);
  const TERMINAL_SET = new Set(['succeeded', 'failed', 'cancelled']);
  const LS_NOTIFIED = 'fg-agent-notified-v1';

  const DEFAULT_CFG = {
    soundEnabled: true,
    sound: 'chime',
    volume: 80,
    onlyBackground: false,
    notifyOnError: false,
    desktopNotify: false,
    startOnAi: true,
    maxConcurrent: 3,
  };

  function loadNotified() {
    try { const arr = JSON.parse(localStorage.getItem(LS_NOTIFIED) || '[]'); return new Set(Array.isArray(arr) ? arr : []); }
    catch (_) { return new Set(); }
  }

  function saveNotified(set) {
    try {
      const arr = Array.from(set);
      const tail = arr.slice(Math.max(0, arr.length - 200));
      localStorage.setItem(LS_NOTIFIED, JSON.stringify(tail));
    } catch (_) {}
  }

  const HUB = {
    cfg: { ...DEFAULT_CFG },
    runs: [],
    spaces: [],
    baseUrl: '',
    online: false,
    initialized: false,
    notified: loadNotified(),
    lastHumanTool: 'url-extract',
    egoOpen: false,
    egoTimer: null,
    egoLoading: false,
    pillOpen: false,
    audioCtx: null,
    buffers: {},
    debug: { soundCount: 0, previewCount: 0, toastCount: 0, plays: [], lastCtxState: '' },
  };
  window.agentHub = HUB;
  window.__agentNotifyDebug = HUB.debug;

  function esc(s) {
    if (typeof escapeHtml === 'function') return escapeHtml(s == null ? '' : String(s));
    return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }

  async function loadHubCfg() {
    try {
      const c = await window.api.getConfig();
      if (c && c.agent) HUB.cfg = { ...DEFAULT_CFG, ...c.agent };
    } catch (_) {}
  }

  /* ---------------- 音效引擎 ---------------- */

  function getAudioCtx() {
    const AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) return null;
    if (!HUB.audioCtx) HUB.audioCtx = new AC();
    return HUB.audioCtx;
  }

  async function getSoundBuffer(ctx, id) {
    const key = 'buf:' + id;
    if (HUB.buffers[key]) return HUB.buffers[key];
    const p = (async () => {
      try {
        const url = new URL('../assets/sounds/' + encodeURIComponent(id) + '.wav', window.location.href).href;
        const r = await fetch(url);
        if (!r.ok) return null;
        const ab = await r.arrayBuffer();
        return await ctx.decodeAudioData(ab.slice(0));
      } catch (_) { return null; }
    })();
    HUB.buffers[key] = p;
    return p;
  }

  function synthFallback(ctx, gain, vol) {
    // 合成兜底：与 chime 同风格的双音上扬铃（C6 -> G6）
    const now = ctx.currentTime;
    [[1046.5, 0, 0.42], [1567.98, 0.135, 0.55]].forEach(([f, off, dur]) => {
      const o = ctx.createOscillator();
      const g = ctx.createGain();
      o.type = 'sine';
      o.frequency.setValueAtTime(f, now + off);
      g.gain.setValueAtTime(0.0001, now + off);
      g.gain.linearRampToValueAtTime(Math.max(0.001, vol), now + off + 0.006);
      g.gain.exponentialRampToValueAtTime(0.0001, now + off + dur);
      o.connect(g).connect(gain);
      o.start(now + off);
      o.stop(now + off + dur + 0.05);
    });
  }

  /** 播放提示音：preview=true 为试听（不计入完成通知次数，便于测试精确断言「只响一声」） */
  async function playSound(id, volumePct, preview = false) {
    const vol = Math.max(0, Math.min(1, (Number(volumePct) || 0) / 100));
    if (vol <= 0) return false;
    const sid = ['chime', 'bell', 'marimba', 'arcade'].includes(id) ? id : 'chime';
    try {
      const ctx = getAudioCtx();
      if (!ctx) return false;
      if (ctx.state === 'suspended') { try { await ctx.resume(); } catch (_) {} }
      HUB.debug.lastCtxState = ctx.state;
      const master = ctx.createGain();
      master.gain.value = 1;
      master.connect(ctx.destination);
      const p = await getSoundBuffer(ctx, sid);
      const buf = p ? await Promise.race([p, new Promise((r) => setTimeout(() => r(null), 250))]) : null;
      if (buf) {
        const src = ctx.createBufferSource();
        src.buffer = buf;
        const g = ctx.createGain();
        g.gain.value = vol;
        src.connect(g).connect(master);
        src.start(0);
      } else {
        synthFallback(ctx, master, vol);
      }
      if (preview) HUB.debug.previewCount += 1;
      else {
        HUB.debug.soundCount += 1;
        HUB.debug.plays.push({ sound: sid, at: Date.now(), ctxState: ctx.state });
      }
      return true;
    } catch (e) {
      HUB.debug.lastError = String(e && e.message || e);
      return false;
    }
  }
  HUB.playSound = (id, vol) => playSound(id || HUB.cfg.sound, vol != null ? vol : HUB.cfg.volume, true);

  function preloadSounds() {
    try {
      const ctx = getAudioCtx();
      if (!ctx) return;
      for (const id of ['chime', 'bell', 'marimba', 'arcade']) getSoundBuffer(ctx, id);
    } catch (_) {}
  }

  /* ---------------- 非模态通知卡片 ---------------- */

  function showToast({ title, body, tone = 'ok', runId = '' }) {
    const host = document.getElementById('agentToasts');
    if (!host) return;
    HUB.debug.toastCount += 1;
    const div = document.createElement('div');
    div.className = 'ag-toast ' + tone;
    div.innerHTML = `
      <div class="ag-toast-ico">${tone === 'err' ? '!' : '✓'}</div>
      <div class="ag-toast-main">
        <div class="ag-toast-title">${esc(title)}</div>
        <div class="ag-toast-body">${esc(body || '')}</div>
      </div>
      ${runId ? `<button type="button" class="ghost ag-toast-btn">查看</button>` : ''}
      <button type="button" class="ag-toast-x" title="关闭" aria-label="关闭">×</button>`;
    const close = () => { if (div.parentNode) div.parentNode.removeChild(div); };
    div.querySelector('.ag-toast-x').onclick = (e) => { e.stopPropagation(); close(); };
    const btn = div.querySelector('.ag-toast-btn');
    if (btn) btn.onclick = (e) => { e.stopPropagation(); close(); if (runId) goAiRunView(runId); };
    div.querySelector('.ag-toast-main').onclick = () => { if (runId) { close(); goAiRunView(runId); } };
    host.appendChild(div);
    while (host.children.length > 4) host.removeChild(host.firstChild);
    setTimeout(close, tone === 'err' ? 10000 : 8000);
  }

  function maybeDesktopNotify(title, body, runId) {
    if (!HUB.cfg.desktopNotify || !('Notification' in window)) return;
    try {
      const send = () => {
        try {
          // silent:true —— 不让系统通知再响一声，保证「完成只响一声（我们自己选的音效）」
          const n = new Notification(title, { body: String(body || '').slice(0, 180), silent: true });
          n.onclick = () => {
            try { window.focus(); } catch (_) {}
            if (runId) goAiRunView(runId);
          };
        } catch (_) {}
      };
      if (Notification.permission === 'granted') send();
      else if (Notification.permission === 'default') Notification.requestPermission().then((p) => { if (p === 'granted') send(); }).catch(() => {});
    } catch (_) {}
  }

  function isUserWatchingRun(run) {
    try {
      if (typeof state === 'object' && state && state.tool === 'ai-browser' && typeof aiUI === 'object' && aiUI) {
        if (aiUI.view === 'run' && aiUI.runId === run.id) return true;
        if (aiUI.view === 'space' && aiUI.spaceId && run.spaceId === aiUI.spaceId) return true;
      }
    } catch (_) {}
    return false;
  }

  function goAiRunView(runId) {
    if (!runId || typeof selectTool !== 'function') return;
    if (typeof state === 'object' && state.tool !== 'ai-browser') selectTool('ai-browser');
    if (typeof aiOpenRun === 'function') aiOpenRun(runId);
  }
  HUB.goAiRunView = goAiRunView;

  function handleRunsSnapshot(runs) {
    if (!Array.isArray(runs)) return;
    if (!HUB.initialized) {
      // 首次拉取：历史已完成的任务绝不补响铃
      for (const r of runs) if (TERMINAL_SET.has(r.status)) HUB.notified.add(r.id);
      HUB.initialized = true;
      saveNotified(HUB.notified);
      return;
    }
    let dirty = false;
    for (const r of runs) {
      if (!r || !r.id || !TERMINAL_SET.has(r.status)) continue;
      if (HUB.notified.has(r.id)) continue;
      HUB.notified.add(r.id);
      dirty = true;

      if (r.status === 'succeeded') {
        const watching = isUserWatchingRun(r);
        if (HUB.cfg.soundEnabled && !(HUB.cfg.onlyBackground && watching)) {
          playSound(HUB.cfg.sound, HUB.cfg.volume, false);
        }
        if (!(HUB.cfg.onlyBackground && watching)) {
          showToast({
            title: 'AI 任务已完成',
            body: (r.goal || '') + (r.result ? ' — ' + String(r.result).slice(0, 80) : ''),
            tone: 'ok',
            runId: r.id,
          });
          maybeDesktopNotify('AI 任务已完成', r.goal || '', r.id);
        }
      } else if (r.status === 'failed') {
        if (HUB.cfg.notifyOnError) {
          playSound(HUB.cfg.sound, HUB.cfg.volume, false);
          showToast({ title: 'AI 任务失败', body: (r.goal || '') + ' — ' + String(r.error || '').slice(0, 100), tone: 'err', runId: r.id });
          maybeDesktopNotify('AI 任务失败', r.goal || '', r.id);
        }
      }
    }
    if (dirty) saveNotified(HUB.notified);
  }

  /* ---------------- 悬浮状态胶囊 ---------------- */

  function activeRuns() {
    return (HUB.runs || []).filter((r) => r && ACTIVE_SET.has(r.status));
  }

  function updateChrome() {
    const act = activeRuns();
    const runningOrQueued = (HUB.runs || []).filter((r) => r && (r.status === 'running' || r.status === 'queued')).length;
    const badge = document.getElementById('egoBadge');
    if (badge) {
      badge.hidden = runningOrQueued <= 0;
      badge.textContent = runningOrQueued > 9 ? '9+' : String(runningOrQueued);
    }
    const egoBtn = document.getElementById('egoSwitchBtn');
    if (egoBtn) egoBtn.classList.toggle('has-active', runningOrQueued > 0);

    const pill = document.getElementById('agentPill');
    if (pill) {
      const onAiTool = (typeof state === 'object' && state && state.tool === 'ai-browser');
      const show = act.length > 0 && !onAiTool;
      pill.hidden = !show;
      if (show) {
        const latest = act.slice().sort((a, b) => String(b.updatedAt || b.createdAt || '').localeCompare(String(a.updatedAt || a.createdAt || '')))[0] || act[0];
        const txt = document.getElementById('agentPillTxt');
        const sub = document.getElementById('agentPillSub');
        if (txt) txt.textContent = 'AI 后台干活中 · ' + act.length + ' 个';
        if (sub) sub.textContent = latest.currentActivity || latest.goal || '';
        const pillDot = pill.querySelector('.agent-pill-dot');
        if (pillDot) pillDot.classList.toggle('wait', act.every((r) => r.status === 'waiting_user'));
      } else if (HUB.pillOpen) {
        HUB.pillOpen = false;
      }
    }
    renderPillPop(act);
  }

  function renderPillPop(act) {
    const pop = document.getElementById('agentPillPop');
    if (!pop) return;
    if (!HUB.pillOpen || !act.length) { pop.hidden = true; return; }
    pop.hidden = false;
    const list = act.slice(0, 5).map((r) => {
      const stTxt = r.status === 'waiting_user' ? '等待人工' : (r.status === 'queued' ? '排队中' : '运行中');
      return `<div class="ag-pill-row" data-pill-run="${esc(r.id)}" role="button" tabindex="0">
        <div class="ag-pill-goal">${esc(r.goal || '')}</div>
        <div class="ag-pill-meta"><span>${stTxt}</span><span> · </span><span>${esc(r.currentActivity || '')}</span><span> · </span><span>步骤</span> ${Number(r.step) || 0}/${Number(r.maxSteps) || 0}</div>
      </div>`;
    }).join('');
    pop.innerHTML = `
      <div class="ag-pill-head"><span>后台 AI 空间</span><button type="button" class="linkbtn" data-pill-act="mute">${HUB.cfg.soundEnabled ? '关闭完成提示音' : '开启完成提示音'}</button></div>
      ${list}
      <div class="ag-pill-foot"><button type="button" class="primary" data-pill-act="go">打开 AI 工作台</button></div>`;
  }

  /* ---------------- ego(lite) 顶部空间切换面板 ---------------- */

  function spaceBadgeInfo(sp, run) {
    const own = sp.ownership || 'user';
    const st = run ? run.status : (sp.runStatus || '');
    if ((st === 'running' || st === 'queued') && own !== 'agentDelegatedToUser') return { cls: 'ai', text: 'AI 干活中' };
    if (own === 'agentDelegatedToUser') return { cls: 'human', text: '你已接管' };
    if (st === 'waiting_user') return { cls: 'wait', text: '待人工' };
    if (own === 'user') return { cls: 'user', text: run ? '结果窗口' : '我的窗口' };
    return { cls: 'idle', text: '空闲' };
  }

  async function egoLoadSpaces(force) {
    if (HUB.egoLoading && !force) return;
    HUB.egoLoading = true;
    try {
      const r = await window.api.emergeAiSpaces().catch(() => null);
      if (r && r.ok) HUB.spaces = r.spaces || [];
    } catch (_) {}
    HUB.egoLoading = false;
  }

  function renderEgoPanel() {
    const panel = document.getElementById('egoPanel');
    if (!panel || !HUB.egoOpen) return;
    const runs = HUB.runs || [];
    const spaces = HUB.spaces || [];
    const curTool = (typeof state === 'object' && state) ? state.tool : '';
    const shownIds = new Set(spaces.map((s) => s.id));
    const unspacedActive = runs.filter((r) => ACTIVE_SET.has(r.status) && (!r.spaceId || !shownIds.has(r.spaceId))).slice(0, 4);

    const spaceRows = spaces.map((sp) => {
      const run = sp.runId ? runs.find((r) => r.id === sp.runId) : null;
      const b = spaceBadgeInfo(sp, run);
      const canTake = b.cls === 'ai';
      const canGive = !!(run && run.status === 'waiting_user');
      const thumb = sp.shotUrl
        ? `<img class="ego-thumb" src="${esc(sp.shotUrl)}?_t=${Date.now()}" alt="" draggable="false">`
        : `<div class="ego-thumb ego-thumb-mock">Window</div>`;
      return `<div class="ego-space-card">
        <div class="ego-space-hit" data-ego-act="open-space" data-space-id="${esc(sp.id)}" role="button" tabindex="0">
          <div class="ego-thumb-wrap">${thumb}<span class="ego-tag ${b.cls}">${b.text}</span></div>
          <div class="ego-space-info">
            <div class="ego-space-name">${esc(sp.goal ? (sp.goal.slice(0, 24)) : (sp.name || '窗口'))}</div>
            <div class="ego-space-sub">${esc(sp.title || sp.url || sp.name || '')}</div>
            <div class="ego-space-ops">
              ${canTake ? `<button type="button" class="ghost ego-mini-btn" data-ego-act="takeover" data-space-id="${esc(sp.id)}">接管</button>` : ''}
              ${canGive ? `<button type="button" class="ghost ego-mini-btn" data-ego-act="handback" data-space-id="${esc(sp.id)}">交还 AI</button>` : ''}
              <button type="button" class="ghost ego-mini-btn danger" data-ego-act="close-space" data-space-id="${esc(sp.id)}">关闭</button>
            </div>
          </div>
        </div>
      </div>`;
    }).join('');

    const queuedRows = unspacedActive.map((r) => `<div class="ego-queued-row" data-ego-act="open-run" data-run-id="${esc(r.id)}" role="button" tabindex="0">
      <span class="ego-tag ai">${r.status === 'queued' ? '排队中' : '运行中'}</span><span class="ego-queued-goal">${esc(r.goal || '')}</span>
    </div>`).join('');

    panel.innerHTML = `
      <div class="ego-panel-head">
        <div><div class="ego-panel-title">ego(lite) · 窗口与空间切换</div><div class="ego-panel-sub">你操作你的界面，AI 在独立空间里干活，互不抢鼠标</div></div>
        <button type="button" class="ag-toast-x" data-ego-act="close" aria-label="关闭">×</button>
      </div>
      <div class="ego-panel-body">
        <div class="ego-sec-h">你的操作界面</div>
        <div class="ego-human-grid">
          <button type="button" class="ego-human-card${curTool !== 'ai-browser' ? ' cur' : ''}" data-ego-act="back-tools">
            <b>FrameGlean 工具台</b>
            <span>${curTool === 'ai-browser' ? '回到视频/爆款库/链接工具' : '继续当前视频/爆款库/链接工具'}</span>
          </button>
          <button type="button" class="ego-human-card" data-ego-act="new-human">
            <b>＋ 我的窗口</b>
            <span>自己浏览网页的独立窗口</span>
          </button>
        </div>
        <div class="ego-sec-h"><span>AI 空间与浏览器窗口</span><span class="ego-sec-n">${spaces.length} 个</span></div>
        ${spaces.length ? `<div class="ego-space-list">${spaceRows}</div>` : (HUB.egoLoading ? '<div class="ego-empty">正在启动内置浏览器空间…</div>' : '<div class="ego-empty">还没有打开的浏览器窗口。点上方「新建任务」让 AI 开工，或新建「我的窗口」。</div>')}
        ${queuedRows ? `<div class="ego-q-list">${queuedRows}</div>` : ''}
      </div>
      <div class="ego-panel-foot">
        <button type="button" class="linkbtn" data-ego-act="workbench">AI 工作台总览</button>
        <span class="ego-foot-sp"></span>
        <button type="button" class="linkbtn" data-ego-act="sound-set">完成提示音设置</button>
        <button type="button" class="linkbtn" data-ego-act="open-set">设置</button>
      </div>`;
  }

  async function openEgoPanel() {
    HUB.egoOpen = true;
    HUB.pillOpen = false;
    const panel = document.getElementById('egoPanel');
    if (panel) panel.hidden = false;
    const btn = document.getElementById('egoSwitchBtn');
    if (btn) btn.classList.add('open');
    renderEgoPanel();
    await egoLoadSpaces();
    renderEgoPanel();
    if (HUB.egoTimer) clearInterval(HUB.egoTimer);
    HUB.egoTimer = setInterval(async () => {
      if (!HUB.egoOpen) return;
      await egoLoadSpaces();
      renderEgoPanel();
    }, 2200);
  }

  function closeEgoPanel() {
    HUB.egoOpen = false;
    const panel = document.getElementById('egoPanel');
    if (panel) panel.hidden = true;
    const btn = document.getElementById('egoSwitchBtn');
    if (btn) btn.classList.remove('open');
    if (HUB.egoTimer) { clearInterval(HUB.egoTimer); HUB.egoTimer = null; }
  }
  window.closeEgoPanel = closeEgoPanel;

  /* ---------------- 后台轮询 ---------------- */

  let polling = false;
  let hubTimer = null;

  function scheduleNext(ms) {
    if (hubTimer) clearTimeout(hubTimer);
    hubTimer = setTimeout(hubTick, ms);
  }

  async function hubTick() {
    if (polling) { scheduleNext(1500); return; }
    polling = true;
    let nextMs = 5000;
    try {
      const r = await window.api.emergeAiMonitor().catch(() => null);
      if (r && r.ok) {
        HUB.online = !!r.running;
        if (r.baseUrl) HUB.baseUrl = r.baseUrl;
        if (r.running && Array.isArray(r.runs)) {
          HUB.runs = r.runs;
          handleRunsSnapshot(r.runs);
          const act = activeRuns();
          nextMs = act.some((x) => x.status !== 'waiting_user') ? 1200 : (act.length ? 1800 : 3000);
        } else {
          // 侧车未运行：无后台任务，低频探测即可（不拉侧车启动）
          nextMs = 6000;
        }
      }
    } catch (_) { nextMs = 5000; }
    if (typeof state === 'object' && state && state.tool !== 'ai-browser') HUB.lastHumanTool = state.tool;
    updateChrome();
    polling = false;
    scheduleNext(nextMs);
  }

  function agentHubRefresh() {
    scheduleNext(40);
  }
  window.agentHubRefresh = agentHubRefresh;

  /* ---------------- 绑定与初始化 ---------------- */

  function bindEvents() {
    const egoBtn = document.getElementById('egoSwitchBtn');
    if (egoBtn) egoBtn.onclick = (e) => {
      e.stopPropagation();
      if (HUB.egoOpen) closeEgoPanel(); else openEgoPanel();
    };

    const panel = document.getElementById('egoPanel');
    if (panel) panel.addEventListener('click', async (e) => {
      const hit = e.target && e.target.closest ? e.target.closest('[data-ego-act]') : null;
      if (!hit) return;
      e.stopPropagation();
      const act = hit.dataset.egoAct;
      const sid = hit.dataset.spaceId;
      if (act === 'close') { closeEgoPanel(); return; }
      if (act === 'back-tools') {
        closeEgoPanel();
        if (typeof state === 'object' && state.tool === 'ai-browser') selectTool(HUB.lastHumanTool || 'url-extract');
        return;
      }
      if (act === 'new-human') {
        closeEgoPanel();
        if (typeof aiCreateHumanWindow === 'function') await aiCreateHumanWindow();
        return;
      }
      if (act === 'open-space') {
        if (typeof openAiSpaceWindow === 'function') openAiSpaceWindow(sid);
        return;
      }
      if (act === 'close-space') {
        if (typeof aiCloseSpaceWindow === 'function') await aiCloseSpaceWindow(sid);
        await egoLoadSpaces(true);
        renderEgoPanel();
        return;
      }
      if (act === 'takeover') {
        await window.api.emergeAiSpaceTakeover({ id: sid }).catch(() => null);
        await egoLoadSpaces(true);
        renderEgoPanel();
        return;
      }
      if (act === 'handback') {
        await window.api.emergeAiSpaceHandback({ id: sid, note: '' }).catch(() => null);
        agentHubRefresh();
        await egoLoadSpaces(true);
        renderEgoPanel();
        return;
      }
      if (act === 'open-run') { closeEgoPanel(); goAiRunView(hit.dataset.runId); return; }
      if (act === 'workbench') { closeEgoPanel(); selectTool('ai-browser'); if (typeof aiGoSpaces === 'function') aiGoSpaces(); return; }
      if (act === 'sound-set') { closeEgoPanel(); if (typeof openSettings === 'function') openSettings('agent'); return; }
      if (act === 'open-set') { closeEgoPanel(); if (typeof openSettings === 'function') openSettings('general'); return; }
    });

    document.addEventListener('mousedown', (e) => {
      if (HUB.egoOpen && panel && egoBtn && !panel.contains(e.target) && e.target !== egoBtn && !egoBtn.contains(e.target)) closeEgoPanel();
      const pill = document.getElementById('agentPill');
      const pop = document.getElementById('agentPillPop');
      if (HUB.pillOpen && pop && pill && !pop.contains(e.target) && !pill.contains(e.target)) {
        HUB.pillOpen = false;
        pop.hidden = true;
      }
    });
    document.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        if (HUB.egoOpen) closeEgoPanel();
        if (HUB.pillOpen) { HUB.pillOpen = false; const pop = document.getElementById('agentPillPop'); if (pop) pop.hidden = true; }
      }
    });

    const pill = document.getElementById('agentPill');
    if (pill) pill.onclick = (e) => {
      e.stopPropagation();
      HUB.pillOpen = !HUB.pillOpen;
      updateChrome();
    };
    const pop = document.getElementById('agentPillPop');
    if (pop) pop.addEventListener('click', async (e) => {
      e.stopPropagation();
      const actBtn = e.target && e.target.closest ? e.target.closest('[data-pill-act]') : null;
      if (actBtn) {
        const a = actBtn.dataset.pillAct;
        if (a === 'go') { HUB.pillOpen = false; updateChrome(); selectTool('ai-browser'); return; }
        if (a === 'mute') {
          HUB.cfg.soundEnabled = !HUB.cfg.soundEnabled;
          try { await window.api.setConfig({ agent: { ...HUB.cfg } }); } catch (_) {}
          renderPillPop(activeRuns());
          return;
        }
      }
      const row = e.target && e.target.closest ? e.target.closest('[data-pill-run]') : null;
      if (row) { HUB.pillOpen = false; updateChrome(); goAiRunView(row.dataset.pillRun); }
    });

    // 用户切工具时立即刷新胶囊显隐（不用等下一轮轮询）
    document.addEventListener('click', (e) => {
      if (e.target && e.target.closest && e.target.closest('.nav-item')) setTimeout(updateChrome, 60);
    });
  }

  async function bootHub() {
    // 注入悬浮胶囊、完成卡片容器与 ego 下拉面板
    const wrap = document.createElement('div');
    wrap.innerHTML = `
      <div id="agentPillPop" class="ag-pill-pop" hidden></div>
      <button type="button" id="agentPill" class="agent-pill" hidden>
        <span class="agent-pill-dot"></span>
        <span class="agent-pill-txtwrap"><b id="agentPillTxt">AI 后台干活中</b><small id="agentPillSub"></small></span>
        <span class="agent-pill-arrow">▴</span>
      </button>
      <div id="agentToasts" class="ag-toasts"></div>
      <div id="egoPanel" class="ego-panel" hidden></div>`;
    while (wrap.firstChild) document.body.appendChild(wrap.firstChild);

    await loadHubCfg();
    bindEvents();
    preloadSounds();
    updateChrome();
    // 首次稍等界面初始化完成后再拉一次快照（历史终态不补响）
    setTimeout(() => scheduleNext(0), 600);
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', () => setTimeout(bootHub, 0));
  else setTimeout(bootHub, 0);
})();
