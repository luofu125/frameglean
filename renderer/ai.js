'use strict';

/* ==================================================================
 * AI 浏览（涌现浏览器侧车）
 * 面向 AI 自主使用的内置浏览器：
 *   Spaces 总览（卡片 + 缩略图，参考 ego lite 的空间总览）
 *   新建任务 / 任务现场（目标、执行步骤、状态、结果、错误全部可见）
 * 由 index.html 在 app.js 之前加载；运行时使用 app.js 的全局工具与状态。
 * ================================================================== */

const AI_STATUS_TEXT = {
  queued: '排队中',
  running: '运行中',
  waiting_user: '等待人工',
  succeeded: '已完成',
  failed: '失败',
  cancelled: '已取消',
};
const AI_STATUS_SHORT = {
  queued: '排队',
  running: '运行中',
  waiting_user: '待人工',
  succeeded: '完成',
  failed: '失败',
  cancelled: '取消',
};
const AI_TOOL_LABEL = {
  open_url: '打开页面',
  snapshot: '获取快照',
  click: '点击',
  fill: '填写',
  press: '按键',
  select_option: '选择',
  scroll: '滚动',
  evaluate: '执行脚本取数',
  screenshot: '截图',
  wait_for: '等待元素',
  tabs: '页签管理',
  handoff: '交还控制权',
  finish: '交付结果',
};
const AI_ACTIVE = new Set(['queued', 'running', 'waiting_user']);
const AI_TERMINAL = new Set(['succeeded', 'failed', 'cancelled']);

const aiUI = {
  view: 'spaces',
  status: null,
  runs: [],
  spaces: [],
  runId: null,
  run: null,
  events: [],
  error: '',
  actionErr: '',
  newErr: '',
  viewErr: '',
  loading: true,
  busy: false,
  draft: { goal: '', url: '', provider: '', maxSteps: 24, keepOpen: true },
  spaceId: null,
  spaceNote: '',
  note: '',
  rawOpen: false,
  sig: '',
  timer: null,
  alive: false,
};

const aiEsc = (s) => (typeof escapeHtml === 'function' ? escapeHtml(s == null ? '' : String(s)) : String(s == null ? '' : s));
const aiTrunc = (s, n) => { const t = String(s == null ? '' : s); return t.length > n ? t.slice(0, n) + '…' : t; };

function aiFmtClock(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const pad = (n) => String(n).padStart(2, '0');
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function aiFmtTime(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const pad = (n) => String(n).padStart(2, '0');
  const now = new Date();
  const sameDay = d.toDateString() === now.toDateString();
  return sameDay
    ? `${pad(d.getHours())}:${pad(d.getMinutes())}`
    : `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function aiFmtDur(startIso, endIso) {
  if (!startIso) return '';
  const a = new Date(startIso).getTime();
  if (!Number.isFinite(a)) return '';
  const b = endIso ? new Date(endIso).getTime() : Date.now();
  const sec = Math.max(0, Math.round((b - a) / 1000));
  if (sec < 60) return sec + 's';
  const m = Math.floor(sec / 60);
  return `${m} 分 ${sec % 60} 秒`;
}

/* ------------------------------------------------------------------ *
 * 入口：renderCustom('ai-browser') 调用
 * ------------------------------------------------------------------ */
function renderAiBrowser() {
  const ff = document.getElementById('formFoot');
  if (ff) ff.hidden = true;
  el.form.innerHTML = `
    <div class="ai-root" id="aiRoot">
      <div class="ai-top" id="aiTop"></div>
      <div class="ai-dyn" id="aiDyn"><div class="ai-loading"><span class="ai-spin"></span>正在连接内置浏览器…</div></div>
    </div>`;
  const dyn = document.getElementById('aiDyn');
  if (dyn) {
    dyn.addEventListener('click', aiOnDynClick);
    dyn.addEventListener('input', aiOnDynInput);
    dyn.addEventListener('keydown', aiOnDynKey);
  }
  aiPaintTop();
  if (aiUI.view === 'new') aiPaintNew();
  else if (aiUI.view === 'run' && aiUI.runId) {
    if (aiUI.run) aiPaintRun(); else aiPaintRunLoading();
  } else if (aiUI.view === 'space' && aiUI.spaceId && typeof aiPaintSpace === 'function') {
    aiPaintSpace(true);
  } else aiPaintSpaces();
  aiStartPoll(0);
}

function aiOnLeave() {
  aiStopPoll();
  if (typeof aiSpaceOnLeave === 'function') aiSpaceOnLeave();
}

function aiStopPoll() {
  aiUI.alive = false;
  if (aiUI.timer) { clearTimeout(aiUI.timer); aiUI.timer = null; }
}

function aiStartPoll(ms) {
  aiUI.alive = true;
  if (aiUI.timer) { clearTimeout(aiUI.timer); aiUI.timer = null; }
  if (typeof state !== 'object' || state.tool !== 'ai-browser') return;
  aiUI.timer = setTimeout(aiPollTick, ms == null ? 200 : ms);
}

async function aiPollTick() {
  aiUI.timer = null;
  if (!aiUI.alive || state.tool !== 'ai-browser') return;
  try { await aiPollOnce(); } catch (_) {}
  if (!aiUI.alive || state.tool !== 'ai-browser') return;
  let d = 0;
  if (aiUI.view === 'spaces') {
    const st = aiUI.status;
    d = st && ((st.activeRuns || 0) + (st.queuedRuns || 0)) > 0 ? 900 : 1800;
  } else if (aiUI.view === 'run') {
    const s = aiUI.run && aiUI.run.status;
    if (s === 'queued') d = 650;
    else if (s === 'running') d = 600;
    else if (s === 'waiting_user') d = 1300;
    else if (!aiUI.run) d = 500;
    else d = 3000;
  } else if (aiUI.view === 'space') {
    d = 850;
  }
  if (d > 0) aiUI.timer = setTimeout(aiPollTick, d);
}

/* ------------------------------------------------------------------ *
 * 顶栏（品牌 + 状态标签 + 操作按钮）
 * ------------------------------------------------------------------ */
function aiPaintTop() {
  const top = document.getElementById('aiTop');
  if (!top) return;
  const st = aiUI.status;
  let chips = '';
  if (st && st.ok) {
    const active = (st.activeRuns || 0) + (st.queuedRuns || 0);
    chips += `<span class="ai-chip">引擎 ${aiEsc(st.engine || 'chromium')}</span>`;
    chips += st.llmConfigured
      ? `<span class="ai-chip ok">AI 模型 · ${aiEsc(st.llmModel || st.model || '')}</span>`
      : `<span class="ai-chip">离线演示可用</span>`;
    if (active > 0) chips += `<span class="ai-chip on">${active} 个运行中</span>`;
  } else if (aiUI.loading) {
    chips += '<span class="ai-chip">正在启动内置浏览器…</span>';
  }
  top.innerHTML = `
    <div class="ai-brand">
      <span class="ai-brand-ico" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.6 2.5 4 5.6 4 9s-1.4 6.5-4 9c-2.6-2.5-4-5.6-4-9s1.4-6.5 4-9z"/>
        </svg>
      </span>
      <div class="ai-brand-txt">
        <div class="ai-brand-title">AI 工作台</div>
        <div class="ai-brand-sub">面向 Agent 的并行空间 · 你操作你的，AI 在后台干它的</div>
      </div>
    </div>
    <div class="ai-top-chips">${chips}</div>
    <div class="ai-top-actions">
      ${aiUI.view !== 'space' ? '<button class="ghost" id="aiTopWin" type="button">窗口视图</button>' : ''}
      ${aiUI.view !== 'spaces' ? '<button class="ghost" id="aiTopSpaces" type="button">Spaces 总览</button>' : ''}
      ${aiUI.view !== 'new' ? '<button class="primary" id="aiTopNew" type="button">＋ 新建任务</button>' : ''}
    </div>`;
  const b1 = document.getElementById('aiTopSpaces');
  if (b1) b1.onclick = aiGoSpaces;
  const b2 = document.getElementById('aiTopNew');
  if (b2) b2.onclick = () => aiOpenNew();
  const b3 = document.getElementById('aiTopWin');
  if (b3) b3.onclick = () => { if (typeof openAiSpaceWindow === 'function') openAiSpaceWindow(aiUI.spaceId); };
}

/* ------------------------------------------------------------------ *
 * Spaces 总览
 * ------------------------------------------------------------------ */
function aiSortRuns(a, b) {
  return String(b.createdAt || '').localeCompare(String(a.createdAt || ''));
}

function aiActiveSpaceCards() {
  const runs = (aiUI.runs || []).slice().sort(aiSortRuns);
  const spaces = aiUI.spaces || [];
  const used = new Set();
  const cards = [];
  for (const sp of spaces) {
    const run = runs.find((r) => r.spaceId === sp.id) || null;
    if (run) used.add(run.id);
    cards.push({ space: sp, run });
  }
  for (const r of runs) {
    if (cards.length >= 8) break;
    if (used.has(r.id)) continue;
    used.add(r.id);
    cards.push({ space: null, run: r });
  }
  return cards.slice(0, 8);
}

function aiThumbPlaceholder() {
  return `<div class="ai-thumb-mock" aria-hidden="true">
    <span class="ai-mock-top"><i></i><i></i><i></i></span>
    <span class="ai-mock-url"></span>
    <span class="ai-mock-body"><b class="ai-mock-logo"></b><b class="ai-mock-search"></b></span>
  </div>`;
}

function aiCardHtml(item) {
  const space = item.space;
  const run = item.run;
  const st = run ? run.status : 'idle';
  const active = run && AI_ACTIVE.has(run.status);
  const name = (run && run.spaceName) || (space && space.name) || 'Space';
  const providerTxt = run ? (run.provider === 'demo' ? '演示策略' : (run.model || 'AI 模型')) : '等待任务';
  const meta = `${(run && run.engine) || 'chromium'} · <span>${aiEsc(providerTxt)}</span>`;
  const badge = run ? `<span class="ai-thumb-badge s-${st}">${aiEsc(AI_STATUS_SHORT[st] || st)}</span>` : '';
  const x = active
    ? `<span class="ai-card-x" data-ai-act="cancel" data-ai-id="${aiEsc(run.id)}" title="取消任务" role="button" aria-label="取消任务">✕</span>`
    : '';
  return `<div class="ai-card${active ? ' active' : ''}${st === 'failed' ? ' failed' : ''}"${run ? ` data-ai-run="${aiEsc(run.id)}"` : ''} role="button" tabindex="0" title="${aiEsc(run ? run.goal : name)}">
    <div class="ai-thumb">
      ${run && run.screenshot ? `<img src="${aiEsc(run.screenshot)}" alt="" draggable="false">` : aiThumbPlaceholder()}
      ${badge}${x}
    </div>
    <div class="ai-card-foot">
      <span class="ai-card-name">${aiEsc(name)}</span>
      <span class="ai-card-meta">${meta}</span>
    </div>
  </div>`;
}

function aiRecentRowHtml(r) {
  const st = r.status || 'queued';
  const when = aiFmtTime(r.endedAt || r.updatedAt || r.createdAt);
  const tail = r.status === 'succeeded' ? String(r.result || '').slice(0, 60)
    : (r.status === 'failed' ? String(r.error || '').slice(0, 60) : '');
  return `<div class="ai-recent-row" data-ai-run="${aiEsc(r.id)}" role="button" tabindex="0">
    <span class="ai-dot s-${st}"></span>
    <span class="ai-recent-goal">${aiEsc(r.goal || '')}</span>
    ${tail ? `<span class="ai-recent-tail">${aiEsc(tail)}</span>` : ''}
    <span class="ai-recent-meta"><span>${aiEsc(AI_STATUS_TEXT[st] || st)}</span> · <span>步骤</span> ${Number(r.step) || 0}/${Number(r.maxSteps) || 0}${when ? ' · ' + aiEsc(when) : ''}</span>
  </div>`;
}

function aiSpacesSig() {
  const st = aiUI.status || {};
  return JSON.stringify([
    st.engine, st.model, st.llmConfigured, st.llmModel, st.activeRuns, st.queuedRuns,
    aiUI.error || '',
    (aiUI.spaces || []).map((s) => `${s.id}:${s.name}:${s.pages ? s.pages.length : 0}`),
    (aiUI.runs || []).map((r) => [r.id, r.status, r.step, r.toolCalls, r.screenshot || '', r.goal, r.spaceId || '', r.currentActivity || ''].join('|')),
  ]);
}

function aiPaintSpaces() {
  const dyn = document.getElementById('aiDyn');
  if (!dyn) return;
  const prevScroll = dyn.scrollTop;
  if (aiUI.loading && !aiUI.status) {
    dyn.innerHTML = '<div class="ai-loading"><span class="ai-spin"></span>正在启动内置浏览器…</div>';
    return;
  }
  if (!aiUI.loading && aiUI.error && !aiUI.status) {
    dyn.innerHTML = `<div class="ai-fatal">
      <div class="ai-fatal-ico">!</div>
      <div class="ai-fatal-title">内置浏览器暂时不可用</div>
      <div class="ai-fatal-msg">${aiEsc(aiUI.error)}</div>
      <div class="ai-fatal-actions">
        <button class="primary" data-ai-act="reload" type="button">重试连接</button>
        <button class="ghost" data-ai-act="open-settings" type="button">打开设置</button>
      </div>
    </div>`;
    return;
  }
  const cards = aiActiveSpaceCards();
  const runs = (aiUI.runs || []).slice().sort(aiSortRuns);
  const errChip = aiUI.error ? `<div class="ai-inline-err">${aiEsc(aiUI.error)}</div>` : '';
  const grid = cards.length ? `
    <div class="ai-grid">
      ${cards.map(aiCardHtml).join('')}
      <div class="ai-card ai-card-add" data-ai-act="new" role="button" tabindex="0" title="新建 AI 任务">
        <span class="ai-add-plus">＋</span>
        <span class="ai-add-txt">新建任务</span>
      </div>
    </div>` : '';
  const recent = runs.length ? `
    <div class="ai-recent">
      <div class="ai-sec-head"><span>最近任务</span><span class="ai-sec-count">${runs.length} 个</span></div>
      <div class="ai-recent-list">${runs.slice(0, 8).map(aiRecentRowHtml).join('')}</div>
    </div>` : '';
  const empty = !cards.length && !runs.length ? `
    <div class="ai-empty">
      <div class="ai-empty-ico" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.6 2.5 4 5.6 4 9s-1.4 6.5-4 9c-2.6-2.5-4-5.6-4-9s1.4-6.5 4-9z"/>
        </svg>
      </div>
      <div class="ai-empty-title">让 AI 自己用浏览器</div>
      <div class="ai-empty-desc">给一个目标，它在独立 Space 的内置浏览器里打开网页、点击、填写并交付结果。<br>每一步的工具调用、状态、截图、结果与错误都清晰可见。</div>
      <button class="primary" data-ai-act="new" type="button">＋ 新建第一个任务</button>
      <div class="ai-empty-tip">可在「设置 → AI 模型」接入 OpenAI 兼容模型；未配置时可先用离线演示策略体验</div>
    </div>` : '';
  dyn.innerHTML = `
    <div class="ai-spaces">
      <div class="ai-spaces-head">
        <div class="ai-spaces-count"><b>${cards.length}</b> Space${cards.length === 1 ? '' : 's'}<span class="ai-spaces-sub">· 每个任务一个独立空间，AI 后台并行互不干扰</span></div>
        <div class="ai-spaces-tools">
          <button type="button" class="ghost ai-win-btn" data-ai-act="win-views" title="在可交互窗口与 AI 空间之间切换">窗口视图</button>
          <button type="button" class="ghost ai-win-btn" data-ai-act="win-new-human" title="新建一个你自己浏览操作的窗口，AI 同时在后台干活">＋ 我的窗口</button>
          <span class="ai-spaces-hint">${aiUI.status ? '引擎 ' + aiEsc(aiUI.status.engine || 'chromium') + ' · 静音后台运行' : ''}</span>
        </div>
      </div>
      ${errChip}
      ${empty}
      ${grid}
      ${recent}
      <div class="ai-hint-pill">点击 Space 查看 AI 当前目标、执行步骤、状态、结果与错误</div>
    </div>`;
  dyn.scrollTop = prevScroll;
}

/* ------------------------------------------------------------------ *
 * 新建任务
 * ------------------------------------------------------------------ */
function aiOpenNew(prefill) {
  if (prefill) {
      aiUI.draft = {
      goal: prefill.goal || '',
      url: prefill.url || '',
      provider: prefill.provider || '',
      maxSteps: prefill.maxSteps || 24,
      keepOpen: prefill.keepOpen !== false,
    };
  }
  aiUI.view = 'new';
  aiUI.newErr = '';
  aiStopPoll();
  if (state.tool !== 'ai-browser') return;
  aiPaintTop();
  aiPaintNew();
}

function aiPaintNew() {
  const dyn = document.getElementById('aiDyn');
  if (!dyn) return;
  const st = aiUI.status;
  const configured = !!(st && st.llmConfigured);
  let provider = aiUI.draft.provider;
  if (provider !== 'demo' && provider !== 'openai') provider = configured ? 'openai' : 'demo';
  aiUI.draft.provider = provider;
  const modelLabel = configured ? `AI 模型 · ${st.llmModel || st.model || ''}` : 'AI 模型（未配置）';
  dyn.innerHTML = `
    <div class="ai-new">
      <div class="ai-new-card">
        <div class="ai-new-kicker">NEW TASK</div>
        <div class="ai-new-title">新建 AI 浏览任务</div>
        <p class="ai-new-desc">给一个目标，AI 会在独立 Space 的内置浏览器里自己打开网页、点击、填写并交付结果；全程可看到当前目标、执行步骤、状态、结果与错误。</p>
        <label class="ai-field"><span>目标</span>
          <textarea id="aiGoal" rows="4" maxlength="4000" placeholder="例如：打开演示站点，搜索「无线耳机」，进入商品详情页，告诉我商品名称和价格"></textarea>
        </label>
        <div class="ai-new-grid">
          <label class="ai-field"><span>起始链接（可选）</span>
            <input id="aiUrl" type="text" spellcheck="false" placeholder="留空则由 AI 从目标中识别，或打开演示站点"></label>
          <label class="ai-field"><span>执行方式</span>
            <select id="aiProvider">
              <option value="openai"${provider === 'openai' ? ' selected' : ''}>${aiEsc(modelLabel)}</option>
              <option value="demo"${provider === 'demo' ? ' selected' : ''}>离线演示策略（无需模型）</option>
            </select></label>
          <label class="ai-field ai-field-narrow"><span>最大步骤</span>
            <input id="aiSteps" type="number" min="1" max="60" step="1" value="${Math.max(1, Math.min(60, Number(aiUI.draft.maxSteps) || 24))}"></label>
        </div>
        <label class="ai-check-row"><input type="checkbox" id="aiKeepOpen"${aiUI.draft.keepOpen !== false ? ' checked' : ''}><span>完成后保留结果窗口供我接手（关掉中间页，只留结果页在窗口切换里）</span></label>
        ${configured ? '' : '<div class="ai-new-note">尚未配置 AI 模型：可先用「离线演示策略」体验完整流程，或去 <button type="button" class="ai-linkbtn" data-ai-act="open-settings">设置 → AI 模型</button> 填写接口地址、模型名与 Key。</div>'}
        <div class="ai-inline-err" id="aiNewErr"${aiUI.newErr ? '' : ' hidden'}>${aiEsc(aiUI.newErr || '')}</div>
        <div class="ai-new-actions">
          <button class="ghost" data-ai-act="spaces" type="button">返回 Spaces</button>
          <span class="ai-new-spacer"></span>
          <button class="primary" id="aiStartBtn" data-ai-act="start" type="button">开始执行</button>
        </div>
      </div>
    </div>`;
  const g = document.getElementById('aiGoal');
  if (g) {
    g.value = aiUI.draft.goal || '';
    g.oninput = () => {
      aiUI.draft.goal = g.value;
      aiUI.newErr = '';
      const e = document.getElementById('aiNewErr');
      if (e) e.hidden = true;
    };
    setTimeout(() => { try { g.focus(); } catch (_) {} }, 30);
  }
  const u = document.getElementById('aiUrl');
  if (u) { u.value = aiUI.draft.url || ''; u.oninput = () => { aiUI.draft.url = u.value; }; }
  const p = document.getElementById('aiProvider');
  if (p) p.onchange = () => { aiUI.draft.provider = p.value; };
  const n = document.getElementById('aiSteps');
  if (n) n.oninput = () => { aiUI.draft.maxSteps = Number(n.value) || 24; };
  const ko = document.getElementById('aiKeepOpen');
  if (ko) ko.onchange = () => { aiUI.draft.keepOpen = ko.checked; };
}

async function aiSubmitNew() {
  if (aiUI.busy) return;
  const draft = aiUI.draft;
  const goal = String(draft.goal || '').trim();
  const errEl = document.getElementById('aiNewErr');
  const showErr = (m) => {
    aiUI.newErr = m;
    if (errEl) { errEl.textContent = m; errEl.hidden = false; }
  };
  if (!goal) { showErr('请先填写目标'); return; }
  const st = aiUI.status;
  const provider = draft.provider === 'demo' ? 'demo' : 'openai';
  if (provider === 'openai' && !(st && st.llmConfigured)) {
    showErr('尚未配置 AI 模型：请到「设置 → AI 模型」填写接口地址、模型名与 Key，或把执行方式改为「离线演示策略」。');
    return;
  }
  const maxSteps = Math.max(1, Math.min(60, Math.round(Number(draft.maxSteps) || 24)));
  aiUI.busy = true;
  const btn = document.getElementById('aiStartBtn');
  if (btn) { btn.disabled = true; btn.textContent = '正在创建…'; }
  const keepOpen = draft.keepOpen !== false;
  const r = await window.api.emergeAiCreate({
    goal,
    url: String(draft.url || '').trim() || undefined,
    provider,
    max_steps: maxSteps,
    keep_open: keepOpen,
  }).catch((e) => ({ ok: false, error: String((e && e.message) || e) }));
  aiUI.busy = false;
  if (!r || !r.ok) {
    if (btn) { btn.disabled = false; btn.textContent = '开始执行'; }
    showErr('创建任务失败：' + ((r && r.error) || '未知错误'));
    return;
  }
  aiUI.run = r.run || null;
  aiUI.runId = r.run && r.run.id;
  aiUI.events = [];
  aiUI.view = 'run';
  aiUI.note = '';
  aiUI.actionErr = '';
  aiUI.viewErr = '';
  aiUI.rawOpen = false;
  aiUI.sig = '';
  aiUI.draft = { goal: '', url: '', provider: '', maxSteps: 24, keepOpen };
  if (typeof agentHubRefresh === 'function') agentHubRefresh();
  aiPaintTop();
  if (aiUI.run) aiPaintRun(); else aiPaintRunLoading();
  aiStartPoll(120);
}

/* ------------------------------------------------------------------ *
 * 任务现场
 * ------------------------------------------------------------------ */
function aiOpenRun(id) {
  if (!id) return;
  aiUI.view = 'run';
  aiUI.runId = id;
  aiUI.run = null;
  aiUI.events = [];
  aiUI.note = '';
  aiUI.actionErr = '';
  aiUI.viewErr = '';
  aiUI.rawOpen = false;
  aiUI.sig = '';
  if (state.tool !== 'ai-browser') return;
  aiPaintTop();
  aiPaintRunLoading();
  aiRefreshRun(true).then(() => aiStartPoll(150));
}

function aiGoSpaces() {
  aiUI.view = 'spaces';
  aiUI.runId = null;
  aiUI.run = null;
  aiUI.events = [];
  aiUI.note = '';
  aiUI.actionErr = '';
  aiUI.viewErr = '';
  aiUI.error = '';
  aiUI.sig = '';
  aiStopPoll();
  if (state.tool !== 'ai-browser') return;
  renderAiBrowser();
}

function aiPaintRunLoading() {
  const dyn = document.getElementById('aiDyn');
  if (!dyn) return;
  dyn.innerHTML = '<div class="ai-loading"><span class="ai-spin"></span>正在读取任务现场…</div>';
}

async function aiRefreshRun(force) {
  if (!aiUI.runId) return;
  const id = aiUI.runId;
  const r = await window.api.emergeAiRun({ id }).catch((e) => ({ ok: false, error: String((e && e.message) || e) }));
  if (aiUI.runId !== id || aiUI.view !== 'run') return;
  if (!r || !r.ok) {
    aiUI.viewErr = (r && r.error) || '读取任务失败';
    aiUI.sig = '';
    aiPaintRun();
    return;
  }
  aiUI.run = r.run;
  aiUI.events = r.events || [];
  aiUI.viewErr = '';
  aiUI.sig = '';
  aiPaintRun();
}

function aiRunSig() {
  const r = aiUI.run || {};
  const lastSeq = aiUI.events.length ? aiUI.events[aiUI.events.length - 1].seq : 0;
  return [
    r.id, r.status, r.step, r.toolCalls, r.llmCalls, r.screenshot || '',
    r.currentActivity || '', r.error || '', r.result || '', r.waitReason || '',
    r.endedAt || '', lastSeq, aiUI.events.length, aiUI.actionErr || '', aiUI.busy ? 1 : 0, aiUI.viewErr || '',
  ].join('\u0001');
}

function aiLatestShot(run, events) {
  for (let i = events.length - 1; i >= 0; i--) {
    const e = events[i];
    if (e.type === 'screenshot' && e.url) return e.url;
  }
  return run && run.screenshot ? run.screenshot : '';
}

function aiPageUrl(run, events) {
  for (let i = events.length - 1; i >= 0; i--) {
    const e = events[i];
    if (e.type === 'tool_result' && e.ok && e.text) {
      const m = String(e.text).match(/https?:\/\/[^\s)"'<>]+/);
      if (m) return m[0].slice(0, 140);
    }
  }
  return (run && run.startUrl) || '';
}

function aiBuildSteps(events) {
  const map = new Map();
  const ensure = (n) => {
    if (!map.has(n)) map.set(n, { n, startedAt: null, text: '', calls: [], byId: new Map(), errors: [] });
    return map.get(n);
  };
  for (const ev of events || []) {
    if (ev.step == null) continue;
    const s = ensure(Number(ev.step));
    switch (ev.type) {
      case 'step_started':
        s.startedAt = ev.ts;
        break;
      case 'assistant_message':
        if (ev.content) s.text = ev.content;
        break;
      case 'tool_call': {
        const c = { callId: ev.callId, name: ev.name, args: ev.args, result: null };
        s.calls.push(c);
        s.byId.set(ev.callId, c);
        break;
      }
      case 'tool_result': {
        let c = s.byId.get(ev.callId);
        if (!c) {
          c = { callId: ev.callId, name: ev.name, args: null, result: null };
          s.calls.push(c);
          s.byId.set(ev.callId, c);
        }
        if (ev.name) c.name = ev.name;
        c.result = { ok: ev.ok, text: ev.text, durationMs: ev.durationMs };
        break;
      }
      case 'error':
        s.errors.push(ev);
        break;
      default:
        break;
    }
  }
  return [...map.values()].sort((a, b) => a.n - b.n);
}

function aiCallHtml(c) {
  let stateHtml = '<span class="ai-call-st run">… 执行中</span>';
  let detail = '';
  if (c.result) {
    const dur = c.result.durationMs != null ? ` · ${c.result.durationMs}ms` : '';
    if (c.result.ok) {
      stateHtml = `<span class="ai-call-st ok">✓ 成功${dur}</span>`;
      const text = String(c.result.text || '');
      detail = `<details class="ai-call-ret"><summary>查看返回内容（${text.length} 字）</summary><pre>${aiEsc(aiTrunc(text, 6000))}</pre></details>`;
    } else {
      stateHtml = `<span class="ai-call-st err">✗ 失败${dur}</span>`;
      detail = `<div class="ai-call-err">${aiEsc(aiTrunc(String(c.result.text || ''), 1200))}</div>`;
    }
  }
  let args = '';
  if (c.args !== undefined && c.args !== null) {
    let t = '';
    try { t = typeof c.args === 'string' ? c.args : JSON.stringify(c.args); } catch (_) { t = String(c.args); }
    if (t) args = `<div class="ai-call-args">${aiEsc(aiTrunc(t, 400))}</div>`;
  }
  return `<div class="ai-call${c.result && c.result.ok === false ? ' error' : ''}">
    <div class="ai-call-head">
      <span class="ai-call-name">${aiEsc(c.name || 'tool')}</span>
      <span class="ai-call-label">${aiEsc(AI_TOOL_LABEL[c.name] || '')}</span>
      ${stateHtml}
    </div>${args}${detail}
  </div>`;
}

function aiRenderSteps(run, steps) {
  if (!steps.length) {
    return `<div class="ai-steps-empty">${run.status === 'queued'
      ? '任务排队中，尚未开始…'
      : (run.status === 'running' ? 'AI 正在思考第 1 步…' : '暂无步骤记录')}</div>`;
  }
  return steps.map((s) => {
    const isCurrent = run.status === 'running' && s.n === (run.currentStep || run.step);
    const anyFail = s.calls.some((c) => c.result && c.result.ok === false);
    let stLabel = '已完成'; let stClass = 'ok';
    if (isCurrent) { stLabel = '进行中'; stClass = 'run'; }
    else if (anyFail) { stLabel = '有错误'; stClass = 'err'; }
    else if (run.status === 'failed' && s.n === run.step) { stLabel = '失败'; stClass = 'err'; }
    else if (run.status === 'cancelled' && s.n === run.step) { stLabel = '已取消'; stClass = ''; }
    else if (!s.calls.length && s.text) { stLabel = '已回复'; stClass = 'ok'; }
    const calls = s.calls.map(aiCallHtml).join('');
    const errs = s.errors.map((e) => `<div class="ai-call-err">⚠ ${aiEsc(e.message || '未知错误')}</div>`).join('');
    return `<div class="ai-step${isCurrent ? ' current' : ''}">
      <div class="ai-step-head">
        <span class="ai-step-no">步骤 ${s.n}${s.startedAt ? ` <em>${aiEsc(aiFmtClock(s.startedAt))}</em>` : ''}</span>
        <span class="ai-step-st ${stClass}">${aiEsc(stLabel)}</span>
      </div>
      ${s.text ? `<div class="ai-step-thought">${aiEsc(s.text)}</div>` : ''}
      ${calls}${errs}
    </div>`;
  }).join('');
}

function aiPaintRun() {
  const dyn = document.getElementById('aiDyn');
  if (!dyn) return;
  const run = aiUI.run;
  if (!run) {
    dyn.innerHTML = `<div class="ai-fatal">
      <div class="ai-fatal-ico">!</div>
      <div class="ai-fatal-title">读取任务失败</div>
      <div class="ai-fatal-msg">${aiEsc(aiUI.viewErr || '找不到该任务')}</div>
      <div class="ai-fatal-actions">
        <button class="primary" data-ai-act="spaces" type="button">返回 Spaces 总览</button>
        <button class="ghost" data-ai-act="reload-run" type="button">重试</button>
      </div>
    </div>`;
    return;
  }
  const events = aiUI.events || [];
  const st = run.status || 'queued';
  const active = AI_ACTIVE.has(st);
  const statusText = AI_STATUS_TEXT[st] || st;
  const steps = aiBuildSteps(events);
  const shot = aiLatestShot(run, events);
  const pageUrl = aiPageUrl(run, events);
  const usage = run.usage || {};
  const started = run.startedAt || run.createdAt;
  const dur = aiFmtDur(started, run.endedAt || null);
  const curStep = Number(run.step) || 0;
  const maxSteps = Number(run.maxSteps) || 24;
  const errorCount = events.filter((e) => e.type === 'error').length;
  const activity = st === 'queued' ? '排队中，等待空闲执行槽位…'
    : st === 'running' ? (run.currentActivity || '执行中…')
      : st === 'waiting_user' ? '等待用户处理'
        : st === 'succeeded' ? '任务完成'
          : st === 'failed' ? '任务失败' : '已取消';

  // 保持滚动位置与输入焦点（轮询刷新时不打断输入）
  const focusedNote = document.activeElement && document.activeElement.id === 'aiResumeNote' ? document.activeElement : null;
  const prevSel = focusedNote ? focusedNote.selectionStart : null;
  const prevScroll = dyn.scrollTop;

  const goalActions = active
    ? `<button class="ghost ai-danger" data-ai-act="cancel-run" type="button"${aiUI.busy ? ' disabled' : ''}>取消任务</button>`
    : `<button class="ghost" data-ai-act="again" type="button">再跑一次</button>`;
  const errHtml = run.status === 'failed'
    ? `<div class="ai-banner err"><b>任务失败</b><span>${aiEsc(run.error || '任务执行失败')}</span></div>` : '';
  const actErrHtml = aiUI.actionErr
    ? `<div class="ai-banner err"><b>操作失败</b><span>${aiEsc(aiUI.actionErr)}</span></div>` : '';
  const handoffHtml = st === 'waiting_user' ? `
    <div class="ai-banner warn">
      <b>等待人工处理</b>
      <span>${aiEsc(run.waitReason || '请人工处理当前页面后继续')}</span>
      <div class="ai-handoff-row">
        <input id="aiResumeNote" type="text" placeholder="处理完成后可补充说明（可选），例如：已登录" value="${aiEsc(aiUI.note || '')}">
        <button class="primary" data-ai-act="resume" type="button"${aiUI.busy ? ' disabled' : ''}>我已完成，继续执行</button>
      </div>
    </div>` : '';
  const resultHtml = st === 'succeeded' && run.result ? `
    <div class="ai-result">
      <div class="ai-result-head"><span class="ai-result-ico">✓</span><span>结果</span></div>
      <div class="ai-result-text">${aiEsc(run.result)}</div>
    </div>` : '';
  const metrics = [
    ['状态', statusText],
    ['执行步骤', `${curStep} / ${maxSteps}`],
    ['工具调用', `${run.toolCalls || 0} 次`],
    ['模型调用', `${run.llmCalls || 0} 次`],
    ['Token 用量', `${usage.total_tokens || 0}`],
    ['耗时', dur || '—'],
    ['事件', `${events.length} 条`],
    ['截图', shot ? '已捕获' : '暂无'],
  ];

  dyn.innerHTML = `
    <div class="ai-run">
      <div class="ai-goal-card">
        <div class="ai-goal-top">
          <span class="ai-kicker">当前目标</span>
          <span class="ai-badge s-${st}"><i></i>${aiEsc(statusText)}</span>
          <span class="ai-goal-space">${aiEsc(run.spaceName || '（尚未创建空间）')}</span>
          <span class="ai-goal-actions">${goalActions}</span>
        </div>
        <div class="ai-goal-text">${aiEsc(run.goal || '')}</div>
        <div class="ai-goal-meta">
          <span>执行方式 <b>${run.provider === 'demo' ? '离线演示策略' : 'AI 模型 ' + aiEsc(run.model || '')}</b></span>
          <span>引擎 <b>${aiEsc(run.engine || 'chromium')}</b></span>
          <span>步骤 <b>${curStep} / ${maxSteps}</b></span>
          <span>当前活动 <b>${aiEsc(activity)}</b></span>
        </div>
      </div>
      ${errHtml}${actErrHtml}${handoffHtml}${resultHtml}
      <div class="ai-run-cols">
        <div class="ai-col-left">
          <div class="ai-panel ai-live">
            <div class="ai-panel-head">
              <span>浏览器现场</span>
              <span class="ai-live-act${active ? ' on' : ''}">${active ? '● ' + aiEsc(activity) : aiEsc(activity)}</span>
            </div>
            <div class="ai-frame">
              <div class="ai-frame-bar">
                <span class="ai-frame-dots"><i></i><i></i><i></i></span>
                <span class="ai-frame-addr" title="${aiEsc(pageUrl)}">${aiEsc(pageUrl || 'about:blank')}</span>
                <span class="ai-frame-tag">${aiEsc(run.engine || 'chromium')}</span>
              </div>
              <div class="ai-frame-body">
                ${shot ? `<img id="aiShot" src="${aiEsc(shot)}" alt="当前页面截图" draggable="false">` : ''}
                <div class="ai-shot-ph" id="aiShotPh"${shot ? ' hidden' : ''}>
                  <span class="ai-shot-ph-ico">◍</span>
                  <span>${active ? '等待页面截图…' : '这次任务没有留下截图'}</span>
                </div>
              </div>
            </div>
            <div class="ai-live-foot">
              <span>步骤 ${curStep} / ${maxSteps}</span>
              ${run.startUrl ? `<span class="ai-live-url" title="${aiEsc(run.startUrl)}">${aiEsc(run.startUrl)}</span>` : ''}
              <span>耗时 ${aiEsc(dur || '—')}</span>
            </div>
          </div>
          <div class="ai-metrics">
            ${metrics.map(([k, v]) => `<div class="ai-metric"><span>${aiEsc(k)}</span><b>${aiEsc(v)}</b></div>`).join('')}
          </div>
        </div>
        <div class="ai-col-right">
          <div class="ai-panel ai-steps-panel">
            <div class="ai-panel-head">
              <span>执行步骤</span>
              <span class="ai-panel-sub">共 ${steps.length} 步 · 工具 ${run.toolCalls || 0} 次${errorCount ? ' · 错误 ' + errorCount + ' 条' : ''}</span>
            </div>
            <div class="ai-steps-list">${aiRenderSteps(run, steps)}</div>
          </div>
          <details class="ai-raw"${aiUI.rawOpen ? ' open' : ''}>
            <summary>原始事件流 · JSONL（${events.length} 条）</summary>
            <pre>${aiEsc(events.slice(-200).map((e) => JSON.stringify(e)).join('\n'))}</pre>
          </details>
        </div>
      </div>
    </div>`;
  dyn.scrollTop = prevScroll;

  const img = document.getElementById('aiShot');
  if (img) img.onerror = () => {
    img.hidden = true;
    const ph = document.getElementById('aiShotPh');
    if (ph) {
      ph.hidden = false;
      const tx = ph.querySelector('span:last-child');
      if (tx) tx.textContent = '截图加载失败，等待下一张…';
    }
  };
  const raw = dyn.querySelector('details.ai-raw');
  if (raw) raw.addEventListener('toggle', () => { aiUI.rawOpen = raw.open; });
  if (focusedNote) {
    const ni = document.getElementById('aiResumeNote');
    if (ni) {
      ni.focus();
      try { ni.selectionStart = ni.selectionEnd = prevSel == null ? ni.value.length : prevSel; } catch (_) {}
    }
  }
}

/* ------------------------------------------------------------------ *
 * 轮询与操作
 * ------------------------------------------------------------------ */
async function aiPollOnce() {
  if (state.tool !== 'ai-browser') return;
  if (aiUI.view === 'space') {
    if (typeof aiSpacePoll === 'function') await aiSpacePoll();
    return;
  }
  if (aiUI.view === 'spaces') {
    const [st, rr, sr] = await Promise.all([
      window.api.emergeAiStatus().catch((e) => ({ ok: false, error: String((e && e.message) || e) })),
      window.api.emergeAiRuns().catch((e) => ({ ok: false, error: String((e && e.message) || e) })),
      window.api.emergeAiSpaces().catch((e) => ({ ok: false, error: String((e && e.message) || e) })),
    ]);
    // 请求期间可能已切到「新建任务 / 任务现场」：丢弃过期结果，别覆盖当前视图
    if (state.tool !== 'ai-browser' || aiUI.view !== 'spaces') return;
    aiUI.loading = false;
    if (!st || !st.ok) {
      const err = (st && st.error) || '内置浏览器启动失败';
      const sig = 'err:' + err;
      aiUI.status = null;
      aiUI.error = err;
      if (sig !== aiUI.sig) { aiUI.sig = sig; aiPaintTop(); aiPaintSpaces(); }
      return;
    }
    aiUI.status = st;
    if (rr && rr.ok) aiUI.runs = (rr.runs || []).slice().sort(aiSortRuns);
    if (sr && sr.ok) aiUI.spaces = sr.spaces || [];
    aiUI.error = (rr && !rr.ok && rr.error) || (sr && !sr.ok && sr.error) || '';
    const sig = aiSpacesSig();
    if (sig !== aiUI.sig) {
      aiUI.sig = sig;
      aiPaintTop();
      aiPaintSpaces();
    } else {
      aiPaintTop();
    }
    return;
  }
  if (aiUI.view === 'run') {
    if (!aiUI.runId) return;
    const id = aiUI.runId;
    const r = await window.api.emergeAiRun({ id }).catch((e) => ({ ok: false, error: String((e && e.message) || e) }));
    if (aiUI.view !== 'run' || aiUI.runId !== id) return;
    if (!r || !r.ok) {
      const sig = 'runerr:' + ((r && r.error) || '');
      if (sig !== aiUI.sig) {
        aiUI.sig = sig;
        aiUI.viewErr = (r && r.error) || '读取任务失败';
        aiPaintRun();
      }
      return;
    }
    aiUI.run = r.run;
    aiUI.events = r.events || [];
    aiUI.viewErr = '';
    // 直接进入任务现场（未经 Spaces 轮询）时补一次侧车状态，供顶栏状态标签显示
    if (!aiUI.status) {
      const st = await window.api.emergeAiStatus().catch(() => null);
      if (st && st.ok) { aiUI.status = st; aiUI.loading = false; }
    }
    const sig = aiRunSig();
    if (sig !== aiUI.sig) {
      aiUI.sig = sig;
      aiPaintTop();
      aiPaintRun();
    }
  }
}

async function aiCancelRun(id) {
  const target = id || aiUI.runId;
  if (!target || aiUI.busy) return;
  aiUI.busy = true;
  aiUI.actionErr = '';
  const r = await window.api.emergeAiCancel({ id: target }).catch((e) => ({ ok: false, error: String((e && e.message) || e) }));
  aiUI.busy = false;
  if (!r || !r.ok) {
    aiUI.actionErr = '取消失败：' + ((r && r.error) || '未知错误');
    if (aiUI.view === 'run') { aiUI.sig = ''; aiPaintRun(); }
    else { aiUI.error = aiUI.actionErr; aiUI.sig = ''; aiPaintSpaces(); }
    aiStartPoll(500);
    return;
  }
  if (aiUI.view === 'run' && aiUI.runId === target) {
    if (r.run && aiUI.run) aiUI.run = { ...aiUI.run, ...r.run };
    aiUI.sig = '';
    aiPaintRun();
    aiStartPoll(150);
  } else {
    aiUI.sig = '';
    aiStartPoll(80);
  }
}

async function aiResume() {
  const id = aiUI.runId;
  if (!id || aiUI.busy) return;
  aiUI.busy = true;
  aiUI.actionErr = '';
  const note = aiUI.note || '';
  const r = await window.api.emergeAiResume({ id, note }).catch((e) => ({ ok: false, error: String((e && e.message) || e) }));
  aiUI.busy = false;
  if (!r || !r.ok) {
    aiUI.actionErr = '继续失败：' + ((r && r.error) || '未知错误');
    aiUI.sig = '';
    aiPaintRun();
    return;
  }
  aiUI.note = '';
  if (r.run) aiUI.run = r.run;
  aiUI.sig = '';
  aiPaintRun();
  aiStartPoll(150);
}

/* ------------------------------------------------------------------ *
 * 事件委托
 * ------------------------------------------------------------------ */
function aiOnDynInput(e) {
  if (e.target && e.target.id === 'aiResumeNote') aiUI.note = e.target.value;
  if (e.target && e.target.id === 'aiWinNote') aiUI.spaceNote = e.target.value;
}

function aiOnDynKey(e) {
  if (!e || !e.target) return;
  if (e.key === 'Enter' && e.target.id === 'aiResumeNote' && !e.shiftKey) {
    e.preventDefault();
    aiResume();
    return;
  }
  if ((e.key === 'Enter' || e.key === ' ') && e.target.matches && e.target.matches('.ai-card[data-ai-run], .ai-recent-row[data-ai-run], .ai-card-add')) {
    e.preventDefault();
    if (e.target.classList.contains('ai-card-add')) aiOpenNew();
    else if (e.target.dataset.aiRun) aiOpenRun(e.target.dataset.aiRun);
  }
}

function aiOnDynClick(e) {
  if (e.target && e.target.id === 'aiShot') {
    try {
      if (document.fullscreenElement) document.exitFullscreen();
      else e.target.requestFullscreen();
    } catch (_) {}
    return;
  }
  const actEl = e.target && e.target.closest ? e.target.closest('[data-ai-act]') : null;
  if (actEl) {
    const act = actEl.dataset.aiAct;
    if (act === 'win-open') { if (typeof openAiSpaceWindow === 'function') openAiSpaceWindow(actEl.dataset.spaceId); return; }
    if (act === 'win-new-human') { if (typeof aiCreateHumanWindow === 'function') aiCreateHumanWindow(); return; }
    if (act === 'win-views') { if (typeof openAiSpaceWindow === 'function') openAiSpaceWindow(aiUI.spaceId); return; }
    if (act === 'win-close') { if (typeof aiCloseSpaceWindow === 'function') aiCloseSpaceWindow(actEl.dataset.spaceId); return; }
    if (act === 'win-takeover') { if (typeof aiSpaceTakeoverCurrent === 'function') aiSpaceTakeoverCurrent(); return; }
    if (act === 'win-handback') { if (typeof aiSpaceHandbackCurrent === 'function') aiSpaceHandbackCurrent(); return; }
    if (act === 'win-back' || act === 'win-forward' || act === 'win-reload') { if (typeof aiSpaceSimpleNav === 'function') aiSpaceSimpleNav(act === 'win-back' ? 'back' : (act === 'win-forward' ? 'forward' : 'reload')); return; }
    if (act === 'win-type') { if (typeof aiSpaceTypeFromBar === 'function') aiSpaceTypeFromBar(); return; }
    if (act === 'win-press') { if (typeof aiSpacePressKey === 'function') aiSpacePressKey(actEl.dataset.key); return; }
    if (act === 'win-ai-follow') { if (typeof aiSpaceFollowWithAi === 'function') aiSpaceFollowWithAi(); return; }
    if (act === 'win-open-run') { aiOpenRun(actEl.dataset.runId); return; }
    if (act === 'win-tab') { if (typeof aiSpaceActivateTab === 'function') aiSpaceActivateTab(actEl.dataset.label); return; }
    if (act === 'new') { aiOpenNew(); return; }
    if (act === 'spaces') { aiGoSpaces(); return; }
    if (act === 'start') { aiSubmitNew(); return; }
    if (act === 'cancel') { aiCancelRun(actEl.dataset.aiId); return; }
    if (act === 'cancel-run') { aiCancelRun(aiUI.runId); return; }
    if (act === 'resume') { aiResume(); return; }
    if (act === 'open-settings') { if (typeof openSettings === 'function') openSettings('ai'); return; }
    if (act === 'reload') {
      aiUI.error = '';
      aiUI.loading = true;
      aiUI.sig = '';
      aiPaintTop();
      aiPaintSpaces();
      aiStartPoll(0);
      return;
    }
    if (act === 'reload-run') { aiRefreshRun(true).then(() => aiStartPoll(150)); return; }
    if (act === 'again') {
      const r = aiUI.run || {};
      const provider = r.provider === 'demo' ? 'demo' : ((aiUI.status && aiUI.status.llmConfigured) ? 'openai' : 'demo');
      aiOpenNew({ goal: r.goal || '', url: r.startUrl || '', provider, maxSteps: r.maxSteps || 24 });
      return;
    }
    return;
  }
  const runEl = e.target && e.target.closest ? e.target.closest('[data-ai-run]') : null;
  if (runEl && runEl.dataset.aiRun) aiOpenRun(runEl.dataset.aiRun);
}
