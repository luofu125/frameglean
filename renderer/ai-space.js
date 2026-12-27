'use strict';

/* ==================================================================
 * AI 窗口现场（view = 'space'）
 * 参考 ego(lite) 的多窗口 Space 模型：
 *  - 顶部窗口标签条可在「我的窗口」和各个「AI 空间」之间随时切换；
 *  - AI 在后台窗口干活时人切走做别的事，AI 不停、不抢鼠标、不出声；
 *  - 点「我接管」AI 在当前动作后安全暂停，人直接在截图上点/滚/打字；
 *    点「交还 AI」后 AI 带着原对话上下文在原空间继续执行；
 *  - 「我的窗口」是纯人工浏览器空间，不绑定 AI 任务，可自由浏览。
 * 依赖 ai.js 的全局 aiUI / aiEsc / aiTrunc / aiPaintTop / aiStartPoll / aiStopPoll 等。
 * ================================================================== */

function aiSpaceFindCur() {
  return (aiUI.spaces || []).find((s) => s.id === aiUI.spaceId) || null;
}

function aiSpaceRunOf(sp) {
  if (!sp) return null;
  const runs = aiUI.runs || [];
  if (sp.runId) return runs.find((r) => r.id === sp.runId) || null;
  return runs.find((r) => r.spaceId === sp.id) || null;
}

/** 当前窗口控制权模式：ai（AI 正在操作）/ stopping（AI 收手暂停中）/ human-takeover（人已接管）/ waiting（待人工）/ user（人的自由窗口） */
function aiSpaceMode(sp, run) {
  if (!sp) return 'loading';
  const own = sp.ownership || 'agent';
  const st = run ? run.status : (sp.runStatus || '');
  if (st === 'running' || st === 'queued') {
    if (own === 'agentDelegatedToUser') return st === 'running' ? 'stopping' : 'human-takeover';
    if (st === 'running') return 'ai';
  }
  if (own === 'agentDelegatedToUser') return 'human-takeover';
  if (st === 'waiting_user') return 'waiting';
  return 'user';
}

function aiSpaceModeLabel(mode) {
  switch (mode) {
    case 'ai': return 'AI 干活中';
    case 'stopping': return 'AI 收手中';
    case 'human-takeover': return '人已接管';
    case 'waiting': return '等待人工';
    case 'user': return '我的窗口';
    default: return '连接中';
  }
}

function aiSpaceCanControl(sp, run) {
  const m = aiSpaceMode(sp, run);
  return m === 'human-takeover' || m === 'waiting' || m === 'user';
}

function openAiSpaceWindow(spaceId) {
  aiUI.view = 'space';
  aiUI.sig = '';
  aiUI.spaceShellKey = '';
  if (spaceId) aiUI.spaceId = spaceId;
  if (typeof selectTool === 'function') selectTool('ai-browser');
  else if (typeof renderAiBrowser === 'function') renderAiBrowser();
  if (typeof closeEgoPanel === 'function') closeEgoPanel();
  if (!aiUI.spaceId) aiOpenDefaultSpaceWindow();
}

async function aiOpenDefaultSpaceWindow() {
  if (!aiUI.spaces || !aiUI.spaces.length) {
    try {
      const r = await window.api.emergeAiSpaces();
      if (r && r.ok) aiUI.spaces = r.spaces || [];
    } catch (_) {}
  }
  if (aiUI.spaces && aiUI.spaces.length) {
    aiUI.spaceId = aiUI.spaces[0].id;
    aiUI.spaceShellKey = '';
    aiPaintSpace(true);
  } else {
    await aiCreateHumanWindow();
  }
}

async function aiCreateHumanWindow(url) {
  if (aiUI.winBusy) return;
  aiUI.winBusy = true;
  try {
    const r = await window.api.emergeAiSpaceCreate({ name: '我的窗口', url: url || undefined });
    if (!r || !r.ok || !r.space) {
      aiSpaceShowOpErr((r && r.error) || '创建窗口失败（请确认内置浏览器已启动）');
      if (typeof wbToast === 'function') wbToast('创建窗口失败：' + ((r && r.error) || '未知错误'), true);
      return null;
    }
    aiUI.spaces = [r.space, ...(aiUI.spaces || []).filter((s) => s.id !== r.space.id)];
    openAiSpaceWindow(r.space.id);
    return r.space;
  } finally {
    aiUI.winBusy = false;
  }
}

async function aiCloseSpaceWindow(spaceId) {
  const sid = spaceId || aiUI.spaceId;
  if (!sid) return;
  const r = await window.api.emergeAiSpaceClose({ id: sid }).catch((e) => ({ ok: false, error: String(e) }));
  if (typeof agentHubRefresh === 'function') agentHubRefresh();
  try {
    const sr = await window.api.emergeAiSpaces();
    if (sr && sr.ok) aiUI.spaces = sr.spaces || [];
  } catch (_) {}
  if (sid !== aiUI.spaceId) {
    if (aiUI.view === 'space') aiSpacePaintDynamic();
    return;
  }
  const rest = (aiUI.spaces || [])[0];
  if (rest) {
    aiUI.spaceId = rest.id;
    aiUI.spaceShellKey = '';
    aiPaintSpace(true);
    aiStartPoll(300);
  } else {
    aiUI.view = 'spaces';
    aiUI.sig = '';
    if (typeof aiPaintTop === 'function') aiPaintTop();
    if (typeof aiPaintSpaces === 'function') aiPaintSpaces();
    if (typeof aiStartPoll === 'function') aiStartPoll(300);
  }
}

/* ---------------- 静态外壳：只随切换窗口重建一次，输入框绝不反复重建 ---------------- */

function aiPaintSpace(force) {
  const dyn = document.getElementById('aiDyn');
  if (!dyn || !aiUI.spaceId) return;
  if (!force && aiUI.spaceShellKey === aiUI.spaceId) { aiSpaceRefreshMeta(); return; }
  aiUI.spaceShellKey = aiUI.spaceId;
  aiUI.spaceSeen = false;
  aiUI.spaceClosed = false;
  aiUI.spaceMetaLoaded = false;
  aiUI.spaceMetaTick = 0;
  aiUI.spaceNote = aiUI.spaceNote || '';
  aiUI.tabsSig = '';
  aiUI.sideSig = '';

  dyn.innerHTML = `
    <div class="ai-win">
      <div class="ai-win-tabs" id="aiWinTabs"></div>
      <div class="ai-win-browser">
        <div class="ai-win-bar">
          <div class="ai-win-navbtns">
            <button type="button" class="ai-ico-btn" data-ai-act="win-back" title="后退" aria-label="后退">‹</button>
            <button type="button" class="ai-ico-btn" data-ai-act="win-forward" title="前进" aria-label="前进">›</button>
            <button type="button" class="ai-ico-btn" data-ai-act="win-reload" title="刷新" aria-label="刷新">⟳</button>
          </div>
          <input id="aiWinUrl" class="ai-win-url" type="text" spellcheck="false" placeholder="输入网址回车跳转（接管或我的窗口下可直接操作）">
          <span class="ai-win-mode" id="aiWinMode">连接中</span>
          <div class="ai-win-pages" id="aiWinPages"></div>
        </div>
        <div class="ai-win-banner" id="aiWinBanner">
          <span class="ai-win-banner-txt" id="aiWinBannerTxt">正在读取窗口状态…</span>
          <div class="ai-win-banner-acts">
            <input id="aiWinNote" type="text" maxlength="500" placeholder="给 AI 的补充说明（可选）" hidden>
            <button type="button" class="ghost ai-win-btn" id="aiWinBtnTakeover" data-ai-act="win-takeover" hidden>我接管（暂停 AI）</button>
            <button type="button" class="primary ai-win-btn" id="aiWinBtnHandback" data-ai-act="win-handback" hidden>交还 AI 继续干</button>
            <button type="button" class="ghost ai-win-btn" id="aiWinBtnFollow" data-ai-act="win-ai-follow" hidden>让 AI 接着干</button>
          </div>
        </div>
        <div class="ai-win-body" id="aiWinBody">
          <div class="ai-win-main">
            <div class="ai-win-viewport" id="aiWinViewport" tabindex="0" title="点击画面后可直接敲键盘（英文/回车等）；中文在下方输入框发送">
              <div class="ai-win-shotph" id="aiWinShotPh"><span class="ai-spin"></span><span>正在加载窗口画面…</span></div>
              <img id="aiSpaceShot" alt="窗口实时画面" draggable="false" hidden>
              <div class="ai-win-livehint" id="aiWinLiveHint"></div>
            </div>
            <div class="ai-win-keybar">
              <input id="aiWinTypeText" type="text" maxlength="2000" placeholder="中文/文字输入：在这里打字后按回车，直接输入到当前页面焦点处">
              <button type="button" class="ghost ai-win-btn" data-ai-act="win-type">输入</button>
              <div class="ai-win-keys">
                <button type="button" class="ai-keycap" data-ai-act="win-press" data-key="Enter">Enter</button>
                <button type="button" class="ai-keycap" data-ai-act="win-press" data-key="Tab">Tab</button>
                <button type="button" class="ai-keycap" data-ai-act="win-press" data-key="Backspace">⌫</button>
                <button type="button" class="ai-keycap" data-ai-act="win-press" data-key="Escape">Esc</button>
              </div>
            </div>
            <div class="ai-win-err" id="aiWinOpErr" hidden></div>
          </div>
          <div class="ai-win-side" id="aiWinSide"></div>
        </div>
        <div class="ai-win-closed" id="aiWinClosed" hidden>
          <div class="ai-win-closed-title">这个窗口已关闭</div>
          <div class="ai-win-closed-sub">可能是你手动关闭了它，或它未开启「完成后保留窗口」。后台其它 AI 任务不受影响。</div>
          <div class="ai-win-banner-acts">
            <button type="button" class="primary" data-ai-act="win-new-human">＋ 新建我的窗口</button>
            <button type="button" class="ghost" data-ai-act="spaces">返回工作台总览</button>
          </div>
        </div>
      </div>
    </div>`;

  const urlEl = document.getElementById('aiWinUrl');
  if (urlEl) urlEl.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      e.stopPropagation();
      const u = urlEl.value.trim();
      if (u) aiSpaceSendInput({ action: 'goto', url: u });
    }
  });
  const noteEl = document.getElementById('aiWinNote');
  if (noteEl) {
    noteEl.value = aiUI.spaceNote || '';
    noteEl.addEventListener('input', () => { aiUI.spaceNote = noteEl.value; });
    noteEl.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); aiSpaceHandbackCurrent(); }
    });
  }
  const typeEl = document.getElementById('aiWinTypeText');
  if (typeEl) typeEl.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); e.stopPropagation(); aiSpaceTypeFromBar(); }
  });

  const vp = document.getElementById('aiWinViewport');
  if (vp) {
    vp.addEventListener('click', (e) => {
      if (e.target && (e.target.closest && e.target.closest('[data-ai-act]'))) return;
      aiSpaceViewportPoint(e);
    });
    vp.addEventListener('dblclick', (e) => {
      e.preventDefault();
      aiSpaceViewportPoint(e, 'dblclick');
    });
    vp.addEventListener('wheel', (e) => {
      if (!aiSpaceViewportControllable()) return;
      e.preventDefault();
      const pos = aiSpaceEventPos(e);
      aiUI.wheelX = pos.x; aiUI.wheelY = pos.y;
      aiUI.wheelAcc = (aiUI.wheelAcc || 0) + e.deltaY;
      if (!aiUI.wheelTimer) {
        aiUI.wheelTimer = setTimeout(() => {
          aiUI.wheelTimer = null;
          const dy = Math.max(-1200, Math.min(1200, Math.round(aiUI.wheelAcc || 0)));
          aiUI.wheelAcc = 0;
          if (dy && aiSpaceViewportControllable()) aiSpaceSendInput({ action: 'wheel', x: aiUI.wheelX || 640, y: aiUI.wheelY || 400, deltaY: dy }, { quiet: true });
        }, 80);
      }
    }, { passive: false });
    vp.addEventListener('keydown', (e) => {
      if (e.target && e.target !== vp) return; // 让地址栏/输入框正常处理键盘
      if (e.ctrlKey || e.metaKey || e.altKey || e.key === 'Process' || e.keyCode === 229) return;
      const specials = new Set(['Enter', 'Backspace', 'Tab', 'Escape', 'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight', 'Delete', 'Home', 'End', 'PageUp', 'PageDown', 'Space']);
      if (specials.has(e.key)) {
        e.preventDefault(); e.stopPropagation();
        aiSpaceSendInput({ action: 'press', key: e.key === 'Space' ? 'Space' : e.key });
      } else if (e.key && e.key.length === 1 && e.key.charCodeAt(0) < 128) {
        e.preventDefault(); e.stopPropagation();
        aiSpaceSendInput({ action: 'type', text: e.key }, { quiet: true });
      }
    });
  }

  aiPaintTop();
  aiSpaceRefreshMeta();
}

function aiSpaceOnLeave() {
  if (aiUI.wheelTimer) { clearTimeout(aiUI.wheelTimer); aiUI.wheelTimer = null; }
  aiUI.shotBusy = false;
}

async function aiSpacePoll() {
  if (aiUI.view !== 'space' || typeof state !== 'object' || state.tool !== 'ai-browser') return;
  aiUI.spaceMetaTick = (aiUI.spaceMetaTick || 0) + 1;
  if (!aiUI.spaceMetaLoaded || aiUI.spaceMetaTick % 2 === 1) await aiSpaceRefreshMeta();
  aiRefreshSpaceShot();
}

async function aiSpaceRefreshMeta() {
  const [sr, rr] = await Promise.all([
    window.api.emergeAiSpaces().catch(() => null),
    window.api.emergeAiRuns().catch(() => null),
  ]);
  if (sr && sr.ok) {
    aiUI.spaces = sr.spaces || [];
    aiUI.spaceMetaLoaded = true;
    if (aiUI.spaces.some((s) => s.id === aiUI.spaceId)) {
      aiUI.spaceSeen = true;
      aiUI.spaceClosed = false;
    } else if (aiUI.spaceSeen) {
      aiUI.spaceClosed = true;
    }
  }
  if (rr && rr.ok) aiUI.runs = rr.runs || [];
  if (typeof aiPaintTop === 'function') aiPaintTop();
  aiSpacePaintDynamic();
}

function aiRefreshSpaceShot() {
  if (aiUI.shotBusy || aiUI.view !== 'space' || aiUI.spaceClosed) return;
  if (typeof state === 'object' && state.tool !== 'ai-browser') return;
  const sp = aiSpaceFindCur();
  if (!sp || !sp.shotUrl) return;
  const sid = aiUI.spaceId;
  aiUI.shotBusy = true;
  const im = new Image();
  im.onload = () => {
    aiUI.shotBusy = false;
    if (aiUI.view !== 'space' || aiUI.spaceId !== sid) return;
    const img = document.getElementById('aiSpaceShot');
    if (img) {
      img.src = im.src;
      img.hidden = false;
      const ph = document.getElementById('aiWinShotPh');
      if (ph) ph.hidden = true;
    }
  };
  im.onerror = () => { aiUI.shotBusy = false; };
  im.src = sp.shotUrl + '?_t=' + Date.now();
}

function aiSpacePaintDynamic() {
  if (aiUI.view !== 'space' || !aiUI.spaceShellKey) return;
  const sp = aiSpaceFindCur();
  const run = aiSpaceRunOf(sp);
  const closedBox = document.getElementById('aiWinClosed');
  const body = document.getElementById('aiWinBody');
  const banner = document.getElementById('aiWinBanner');
  const bar = document.querySelector('.ai-win-bar');
  if (closedBox) closedBox.hidden = !aiUI.spaceClosed;
  if (body) body.style.display = aiUI.spaceClosed ? 'none' : '';
  if (banner) banner.style.display = aiUI.spaceClosed ? 'none' : '';
  if (bar) bar.style.display = aiUI.spaceClosed ? 'none' : '';

  // 顶部窗口标签条
  const tabsEl = document.getElementById('aiWinTabs');
  if (tabsEl) {
    const tabsSig = JSON.stringify([
      aiUI.spaceId,
      (aiUI.spaces || []).map((s) => `${s.id}|${s.name}|${s.ownership}|${s.runStatus || ''}|${s.goal || ''}`),
    ]);
    if (tabsSig !== aiUI.tabsSig) {
      aiUI.tabsSig = tabsSig;
      const chips = (aiUI.spaces || []).map((s) => {
        const r = s.runId ? (aiUI.runs || []).find((x) => x.id === s.runId) : null;
        const mode = aiSpaceMode(s, r);
        const short = s.ownership === 'user' && !r ? '我的窗口' : aiTrunc(s.goal || s.name || '窗口', 14);
        const on = s.id === aiUI.spaceId ? ' on' : '';
        return `<div class="ai-win-tab${on} m-${mode}" data-ai-act="win-open" data-space-id="${aiEsc(s.id)}" role="button" tabindex="0" title="${aiEsc(s.title || s.name || '')}">
          <span class="ai-win-dot m-${mode}"></span><span class="ai-win-tab-txt">${aiEsc(short)}</span>
          <span class="ai-win-tab-x" data-ai-act="win-close" data-space-id="${aiEsc(s.id)}" title="关闭窗口" role="button" aria-label="关闭窗口">×</span>
        </div>`;
      }).join('');
      tabsEl.innerHTML = `${chips}
        <button type="button" class="ai-win-tabbtn" data-ai-act="win-new-human" title="新建一个你自己浏览的窗口">＋ 我的窗口</button>
        <button type="button" class="ai-win-tabbtn ai" data-ai-act="new" title="新建 AI 自主任务">＋ AI 任务</button>`;
    }
  }

  if (!sp || aiUI.spaceClosed) return;
  const mode = aiSpaceMode(sp, run);
  const modeEl = document.getElementById('aiWinMode');
  if (modeEl) {
    modeEl.textContent = (mode === 'user' && run) ? '结果窗口' : aiSpaceModeLabel(mode);
    modeEl.className = 'ai-win-mode m-' + mode;
  }
  const urlEl = document.getElementById('aiWinUrl');
  if (urlEl && document.activeElement !== urlEl) {
    const u = sp.url || '';
    if (urlEl.value !== u) urlEl.value = u;
    urlEl.title = u;
  }

  // 页签 pills（一个 Space 内有多个 p1/p2 时可切换）
  const pagesEl = document.getElementById('aiWinPages');
  if (pagesEl) {
    const pages = sp.pages || [];
    pagesEl.innerHTML = pages.length > 1
      ? pages.map((p) => `<button type="button" class="ai-win-pg${p.active ? ' on' : ''}" data-ai-act="win-tab" data-label="${aiEsc(p.label)}" title="${aiEsc(p.title || p.url || p.label)}">${aiEsc(p.label)}</button>`).join('')
      : '';
  }

  const txt = document.getElementById('aiWinBannerTxt');
  const bTake = document.getElementById('aiWinBtnTakeover');
  const bBack = document.getElementById('aiWinBtnHandback');
  const bFollow = document.getElementById('aiWinBtnFollow');
  const noteEl = document.getElementById('aiWinNote');
  const hint = document.getElementById('aiWinLiveHint');
  const canCtrl = aiSpaceCanControl(sp, run);

  if (txt) {
    const goalShort = aiTrunc((run && run.goal) || sp.goal || '', 46);
    txt.textContent = mode === 'ai' ? 'AI 正在干活：' + goalShort + '（你可以切走做别的，后台不停）'
      : mode === 'stopping' ? 'AI 正在收手当前这一步，马上交给你…'
      : mode === 'human-takeover' ? (run && run.status === 'waiting_user' ? '你已接管，AI 已暂停不会抢鼠标；操作完点右侧交还 AI' : '你已接管此窗口，可直接在画面里操作')
      : mode === 'waiting' ? '等待人工处理：' + aiTrunc((run && run.waitReason) || '请在画面里处理后继续', 60)
      : (run ? '结果窗口已留给你（可直接操作）' : '这是你的窗口，可直接点击、滚动与输入');
  }
  if (bTake) {
    bTake.hidden = !(mode === 'ai');
    bTake.disabled = !!aiUI.winActBusy;
  }
  if (bBack) {
    bBack.hidden = !(run && run.status === 'waiting_user' && (mode === 'human-takeover' || mode === 'waiting' || mode === 'stopping'));
    bBack.disabled = !!aiUI.winActBusy;
  }
  if (bFollow) bFollow.hidden = mode !== 'user';
  if (noteEl) {
    const showNote = !!(bBack && !bBack.hidden);
    noteEl.hidden = !showNote;
    if (document.activeElement !== noteEl && noteEl.value !== (aiUI.spaceNote || '')) noteEl.value = aiUI.spaceNote || '';
  }
  if (hint) {
    hint.textContent = canCtrl
      ? '可操作：点画面=点击 · 滚轮=滚动 · 点画面后可直接敲键盘；中文在下方框里回车输入'
      : (mode === 'stopping' ? 'AI 收手中，请稍候…' : '正在观看 AI 现场（点击不会抢鼠标；想自己动手点上方「我接管」）');
  }

  // 右侧摘要卡（无文本输入框，按签名重建安全）
  const side = document.getElementById('aiWinSide');
  if (side) {
    const sideSig = JSON.stringify([
      sp.name, sp.ownership, sp.title, sp.url, sp.pages ? sp.pages.length : 0,
      run ? [run.id, run.status, run.step, run.maxSteps, run.currentActivity, run.result, run.error, run.goal, run.waitReason] : null,
    ]);
    if (sideSig !== aiUI.sideSig) {
      aiUI.sideSig = sideSig;
      const runCard = run ? `
        <div class="ai-win-card">
          <div class="ai-win-card-h"><span>关联 AI 任务</span><span class="ai-badge s-${aiEsc(run.status)}">${aiEsc(AI_STATUS_TEXT[run.status] || run.status)}</span></div>
          <div class="ai-win-goal">${aiEsc(run.goal || '')}</div>
          <div class="ai-win-kv"><span>当前活动</span><b>${aiEsc(run.currentActivity || '—')}</b></div>
          <div class="ai-win-kv"><span>步骤</span><b>${Number(run.step) || 0} / ${Number(run.maxSteps) || 0}</b></div>
          ${run.result ? `<div class="ai-win-result">${aiEsc(aiTrunc(run.result, 180))}</div>` : ''}
          ${run.error ? `<div class="ai-win-error">${aiEsc(aiTrunc(run.error, 180))}</div>` : ''}
          ${run.waitReason ? `<div class="ai-win-wait">${aiEsc(aiTrunc(run.waitReason, 140))}</div>` : ''}
          <div class="ai-win-card-acts">
            <button type="button" class="ghost" data-ai-act="win-open-run" data-run-id="${aiEsc(run.id)}">完整步骤</button>
            ${AI_ACTIVE.has(run.status) ? `<button type="button" class="ghost ai-danger" data-ai-act="cancel" data-ai-id="${aiEsc(run.id)}">取消任务</button>` : ''}
          </div>
        </div>` : `<div class="ai-win-card">
          <div class="ai-win-card-h"><span>我的浏览器窗口</span></div>
          <div class="ai-win-card-sub">不绑定 AI 任务，随你自由浏览。也可以把当前页面交给 AI 接着处理。</div>
        </div>`;
      side.innerHTML = `${runCard}
        <div class="ai-win-card">
          <div class="ai-win-card-h"><span>窗口信息</span></div>
          <div class="ai-win-kv"><span>空间</span><b title="${aiEsc(sp.name || '')}">${aiEsc(aiTrunc(sp.name || '', 22))}</b></div>
          <div class="ai-win-kv"><span>页签</span><b>${sp.pages ? sp.pages.length : 1} 个</b></div>
          <div class="ai-win-title-line" title="${aiEsc(sp.title || '')}">${aiEsc(aiTrunc(sp.title || '（空页面）', 40))}</div>
          <div class="ai-win-card-acts">
            <button type="button" class="ghost" data-ai-act="win-close" data-space-id="${aiEsc(sp.id)}">关闭窗口</button>
            <button type="button" class="ghost" data-ai-act="spaces">空间总览</button>
          </div>
        </div>`;
    }
  }
}

/* ---------------- 人工输入与接管/交还动作 ---------------- */

function aiSpaceViewportControllable() {
  const sp = aiSpaceFindCur();
  if (!sp) return false;
  return aiSpaceCanControl(sp, aiSpaceRunOf(sp));
}

function aiSpaceEventPos(e) {
  const img = document.getElementById('aiSpaceShot');
  if (!img || !img.naturalWidth || !img.naturalHeight) return null;
  const r = img.getBoundingClientRect();
  const px = Math.max(0, Math.min(img.naturalWidth, Math.round((e.clientX - r.left) * (img.naturalWidth / r.width))));
  const py = Math.max(0, Math.min(img.naturalHeight, Math.round((e.clientY - r.top) * (img.naturalHeight / r.height))));
  return { x: px, y: py };
}

function aiSpaceViewportPoint(e, type) {
  const vp = document.getElementById('aiWinViewport');
  if (vp) { try { vp.focus({ preventScroll: true }); } catch (_) {} }
  const sp = aiSpaceFindCur();
  if (!sp) return;
  if (!aiSpaceCanControl(sp, aiSpaceRunOf(sp))) {
    const mode = aiSpaceMode(sp, aiSpaceRunOf(sp));
    aiSpaceShowOpErr(mode === 'stopping' ? 'AI 正在收手最后一步，马上就可以操作了' : 'AI 正在操作这个窗口；想自己动手请先点上方「我接管（暂停 AI）」');
    return;
  }
  const pos = aiSpaceEventPos(e);
  if (!pos) return;
  aiSpaceSendInput({ action: type === 'dblclick' ? 'dblclick' : 'click', x: pos.x, y: pos.y });
}

let aiOpErrTimer = null;
function aiSpaceShowOpErr(msg) {
  const el = document.getElementById('aiWinOpErr');
  if (!el) return;
  el.textContent = msg || '';
  el.hidden = !msg;
  if (aiOpErrTimer) clearTimeout(aiOpErrTimer);
  if (msg) aiOpErrTimer = setTimeout(() => { el.hidden = true; }, 5000);
}

async function aiSpaceSendInput(payload, opts = {}) {
  const sid = aiUI.spaceId;
  if (!sid || aiUI.spaceClosed) return null;
  const r = await window.api.emergeAiSpaceInput({ id: sid, ...payload }).catch((e) => ({ ok: false, error: String(e) }));
  if (!r || !r.ok) {
    if (!opts.quiet) aiSpaceShowOpErr((r && r.error) || '操作发送失败');
    if (typeof aiSpaceRefreshMeta === 'function') aiSpaceRefreshMeta();
    return null;
  }
  aiSpaceShowOpErr('');
  if (r.space) {
    aiUI.spaces = (aiUI.spaces || []).map((s) => (s.id === sid ? { ...s, ...r.space, shotUrl: s.shotUrl || r.space.shotUrl } : s));
  }
  const delay = opts.refreshDelay !== undefined ? opts.refreshDelay : 180;
  if (aiUI.shotTimer) clearTimeout(aiUI.shotTimer);
  aiUI.shotTimer = setTimeout(() => { aiRefreshSpaceShot(); }, delay);
  return r;
}

async function aiSpaceTypeFromBar() {
  const el = document.getElementById('aiWinTypeText');
  const txt = el ? el.value : '';
  if (!txt) return;
  if (!aiSpaceViewportControllable()) {
    aiSpaceShowOpErr('当前是 AI 控制状态，请先点「我接管」再手动输入');
    return;
  }
  const r = await aiSpaceSendInput({ action: 'type', text: txt });
  if (r && el) el.value = '';
}

async function aiSpacePressKey(key) {
  if (!key) return;
  if (!aiSpaceViewportControllable()) {
    aiSpaceShowOpErr('当前是 AI 控制状态，请先点「我接管」再按键');
    return;
  }
  await aiSpaceSendInput({ action: 'press', key });
}

async function aiSpaceSimpleNav(action) {
  if (!aiSpaceViewportControllable()) {
    aiSpaceShowOpErr('请先点「我接管」或切换到「我的窗口」再手动导航');
    return;
  }
  await aiSpaceSendInput({ action });
}

async function aiSpaceActivateTab(label) {
  if (!aiUI.spaceId || !label) return;
  await aiSpaceActivatePage(label);
}

async function aiSpaceActivatePage(label) {
  const sid = aiUI.spaceId;
  if (!sid || !label) return;
  // 通过通用请求：activate 单独加一个 preload 桥更干净，这里若可用则直接调用
  if (window.api.emergeAiSpaceActivate) {
    const r = await window.api.emergeAiSpaceActivate({ id: sid, label }).catch(() => null);
    if (r && r.ok && r.space) {
      aiUI.spaces = (aiUI.spaces || []).map((s) => (s.id === sid ? { ...s, ...r.space } : s));
    }
  }
  aiUI.sideSig = '';
  aiSpaceRefreshMeta().then(() => aiRefreshSpaceShot());
}

async function aiSpaceTakeoverCurrent() {
  if (!aiUI.spaceId || aiUI.winActBusy) return;
  aiUI.winActBusy = true;
  try {
    const r = await window.api.emergeAiSpaceTakeover({ id: aiUI.spaceId });
    if (!r || !r.ok) { aiSpaceShowOpErr((r && r.error) || '接管失败'); return; }
    if (typeof agentHubRefresh === 'function') agentHubRefresh();
    aiSpaceShowOpErr('');
    await aiSpaceRefreshMeta();
  } finally {
    aiUI.winActBusy = false;
  }
}

async function aiSpaceHandbackCurrent() {
  if (!aiUI.spaceId || aiUI.winActBusy) return;
  const noteEl = document.getElementById('aiWinNote');
  const note = (noteEl ? noteEl.value : aiUI.spaceNote || '').trim();
  aiUI.winActBusy = true;
  try {
    const r = await window.api.emergeAiSpaceHandback({ id: aiUI.spaceId, note });
    if (!r || !r.ok) { aiSpaceShowOpErr((r && r.error) || '交还失败'); return; }
    aiUI.spaceNote = '';
    if (noteEl) noteEl.value = '';
    if (typeof agentHubRefresh === 'function') agentHubRefresh();
    aiSpaceShowOpErr('');
    await aiSpaceRefreshMeta();
  } finally {
    aiUI.winActBusy = false;
  }
}

async function aiSpaceFollowWithAi() {
  const sp = aiSpaceFindCur();
  const u = sp ? (sp.url || '') : '';
  if (typeof aiOpenNew === 'function') {
    aiOpenNew({ goal: '', url: u && u.startsWith('http') ? u : '', provider: '' });
  }
}
