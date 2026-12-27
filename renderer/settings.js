'use strict';

/* ==================================================================
 * 统一设置（设置里有全部可修改项）
 * ------------------------------------------------------------------
 * 入口：标题栏右上角「设置」按钮 / 侧栏底部「设置」按钮
 * 分区：通用 · AI 模型 · 链接解析 · 下载与预览 · 内置浏览器与视觉 · 环境与路径
 * 由 index.html 在 app.js 之前加载；运行时使用 app.js 的全局工具与状态。
 * ================================================================== */

const setUI = {
  mask: null,
  tab: 'general',
  data: null,
  loading: false,
  error: '',
  msg: '',
  msgErr: false,
  aiEye: false,
};

const SET_TABS = [
  ['general', '通用'],
  ['agent', 'Agent 与提示音'],
  ['ai', 'AI 模型'],
  ['parse', '链接解析'],
  ['download', '下载与预览'],
  ['browser', '内置浏览器与视觉'],
  ['env', '环境与路径'],
];

function ensureSettingsModal() {
  if (setUI.mask) return;
  const div = document.createElement('div');
  div.className = 'set-mask';
  div.id = 'setMask';
  div.hidden = true;
  div.innerHTML = `
    <div class="set-modal" role="dialog" aria-modal="true" aria-label="设置">
      <div class="set-head">
        <div class="set-head-main">
          <span class="set-logo">设</span>
          <div>
            <div class="set-title">设置</div>
            <div class="set-sub" id="setSub">全部可修改项都在这里 · 保存即写入本机配置</div>
          </div>
        </div>
        <button class="set-x" id="setClose" type="button" title="关闭" aria-label="关闭">✕</button>
      </div>
      <div class="set-body">
        <nav class="set-tabs" id="setTabs"></nav>
        <div class="set-content" id="setContent"></div>
      </div>
      <div class="set-foot">
        <span class="set-foot-msg" id="setMsg"></span>
        <span class="set-foot-spacer"></span>
        <button class="ghost" id="setDone" type="button">完成</button>
      </div>
    </div>`;
  document.body.appendChild(div);
  setUI.mask = div;
  div.addEventListener('mousedown', (e) => { if (e.target === div) closeSettings(); });
  document.getElementById('setClose').onclick = closeSettings;
  document.getElementById('setDone').onclick = closeSettings;
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && setUI.mask && !setUI.mask.hidden) closeSettings();
  });
}

function setMsg(text, isErr) {
  setUI.msg = text || '';
  setUI.msgErr = !!isErr;
  const el = document.getElementById('setMsg');
  if (!el) return;
  el.textContent = setUI.msg;
  el.classList.toggle('err', setUI.msgErr);
}

function bindSettingsUI() {
  ensureSettingsModal();
  const b1 = document.getElementById('settingsBtn');
  if (b1) b1.onclick = () => openSettings();
  const b2 = document.getElementById('settingsBtnSide');
  if (b2) b2.onclick = () => openSettings();
}

async function openSettings(tab) {
  ensureSettingsModal();
  if (tab && SET_TABS.some(([id]) => id === tab)) setUI.tab = tab;
  setUI.mask.hidden = false;
  setMsg('');
  setUI.loading = true;
  renderSettingsTabs();
  const content = document.getElementById('setContent');
  if (content) content.innerHTML = '<div class="set-loading">正在读取本机配置…</div>';
  await reloadSettings();
  renderSettingsTabs();
  renderSettingsBody();
}

function closeSettings() {
  if (setUI.mask) setUI.mask.hidden = true;
  setMsg('');
}

async function reloadSettings() {
  setUI.error = '';
  try {
    const [cfg, ai, info, wb, dirs] = await Promise.all([
      window.api.getConfig(),
      window.api.aiConfig(),
      window.api.info(),
      window.api.wbState().catch(() => ({ root: '', state: null })),
      window.api.getDirs().catch(() => ({})),
    ]);
    setUI.data = { cfg: cfg || {}, ai: ai || {}, info: info || {}, wb: wb || {}, dirs: dirs || {} };
  } catch (e) {
    setUI.error = String((e && e.message) || e);
  }
  setUI.loading = false;
}

function renderSettingsTabs() {
  const el2 = document.getElementById('setTabs');
  if (!el2) return;
  el2.innerHTML = SET_TABS.map(([id, label]) =>
    `<button type="button" class="set-tab${id === setUI.tab ? ' on' : ''}" data-set-tab="${id}">${escapeHtml(label)}</button>`).join('');
  el2.querySelectorAll('[data-set-tab]').forEach((b) => {
    b.onclick = () => {
      setUI.tab = b.dataset.setTab;
      setMsg('');
      renderSettingsTabs();
      renderSettingsBody();
    };
  });
}

function renderSettingsBody() {
  const host = document.getElementById('setContent');
  if (!host) return;
  if (setUI.loading) { host.innerHTML = '<div class="set-loading">正在读取本机配置…</div>'; return; }
  if (setUI.error || !setUI.data) {
    host.innerHTML = `<div class="set-loading err">读取配置失败：${escapeHtml(setUI.error || '未知错误')}</div>`;
    return;
  }
  const d = setUI.data;
  switch (setUI.tab) {
    case 'agent': host.innerHTML = setHtmlAgent(d); bindSetAgent(); break;
    case 'ai': host.innerHTML = setHtmlAi(d); bindSetAi(); break;
    case 'parse': host.innerHTML = setHtmlParse(d); bindSetParse(); break;
    case 'download': host.innerHTML = setHtmlDownload(d); bindSetDownload(); break;
    case 'browser': host.innerHTML = setHtmlBrowser(d); bindSetBrowser(); break;
    case 'env': host.innerHTML = setHtmlEnv(d); bindSetEnv(); break;
    default: host.innerHTML = setHtmlGeneral(d); bindSetGeneral(); break;
  }
  host.scrollTop = 0;
}

/* ---------------- 通用 ---------------- */
function setHtmlGeneral(d) {
  const lang = d.cfg.language === 'en' ? 'en' : 'zh';
  const ver = (d.info && d.info.appVersion) || '';
  const dirs = d.dirs || {};
  return `
    <div class="set-sec-title">通用</div>
    <div class="set-card">
      <div class="set-row">
        <div class="set-row-txt"><b>界面语言</b><em>中文 / English，切换后立即生效并保存</em></div>
        <div class="langseg" id="setLangSeg">
          <button type="button" data-lang="zh" class="${lang === 'zh' ? 'on' : ''}">中文</button>
          <button type="button" data-lang="en" class="${lang === 'en' ? 'on' : ''}">English</button>
        </div>
      </div>
      <div class="set-row">
        <div class="set-row-txt"><b>自动检查更新</b><em>启动时检查一次 GitHub Release，发现新版本会提示</em></div>
        <label class="switch" title="自动检查更新">
          <input type="checkbox" id="setAutoUpd" ${d.cfg.autoCheckUpdate !== false ? 'checked' : ''}>
          <span class="sw-track"><span class="sw-thumb"></span></span>
        </label>
      </div>
    </div>
    <div class="set-sec-title">默认保存位置 <span class="set-sec-hint">下载视频与字幕的默认目录；未设置时首次保存询问（默认系统「视频」「文档」文件夹）</span></div>
    <div class="set-card">
      ${setDirRowHtml('Video', '下载视频保存位置', dirs.videoDir)}
      ${setDirRowHtml('Sub', '字幕保存位置', dirs.subDir)}
    </div>
    <div class="set-sec-title">关于</div>
    <div class="set-card">
      <div class="set-row">
        <div class="set-row-txt"><b>拾帧 FrameGlean</b><em>版本 v${escapeHtml(ver)} · GPL-3.0 · 本地视频处理桌面工具</em></div>
        <button class="ghost" id="setOpenAbout" type="button">关于与免责声明</button>
      </div>
    </div>`;
}

function setDirRowHtml(cap, label, dir) {
  return `
      <div class="set-row">
        <div class="set-row-txt"><b>${escapeHtml(label)}</b><em class="set-path">${escapeHtml(dir || '未设置 · 首次保存时询问')}</em></div>
        <div class="set-btnrow">
          <button class="ghost" id="set${cap}DirPick" type="button">更改</button>
          ${dir ? `<button class="ghost" id="set${cap}DirOpen" type="button">打开</button><button class="ghost" id="set${cap}DirClear" type="button">恢复默认</button>` : ''}
        </div>
      </div>`;
}

function bindSetGeneral() {
  const seg = document.getElementById('setLangSeg');
  if (seg) {
    seg.querySelectorAll('button').forEach((b) => {
      b.onclick = async () => {
        const l = b.dataset.lang === 'en' ? 'en' : 'zh';
        await setLanguage(l);
        if (setUI.data) setUI.data.cfg.language = l;
        renderSettingsTabs();
        renderSettingsBody();
      };
    });
  }
  const sw = document.getElementById('setAutoUpd');
  if (sw) sw.onchange = async () => {
    const r = await window.api.setConfig({ autoCheckUpdate: sw.checked });
    if (setUI.data && r) setUI.data.cfg.autoCheckUpdate = sw.checked;
    setMsg(sw.checked ? '已开启自动检查更新' : '已关闭自动检查更新');
  };
  const about = document.getElementById('setOpenAbout');
  if (about) about.onclick = () => { closeSettings(); if (typeof selectTool === 'function') selectTool('about'); };
  const bindDir = (kind) => {
    const cap = kind === 'sub' ? 'Sub' : 'Video';
    const key = kind === 'sub' ? 'subDir' : 'videoDir';
    const pick = document.getElementById('set' + cap + 'DirPick');
    if (pick) pick.onclick = async () => {
      const r = await window.api.pickDir(kind);
      if (!r || !r.ok || !r.dir) return;
      if (setUI.data && setUI.data.dirs) setUI.data.dirs[key] = r.dir;
      if (typeof syncDirLabel === 'function') syncDirLabel(kind);
      renderSettingsBody();
      setMsg(kind === 'sub' ? '字幕保存位置已更新' : '视频保存位置已更新');
    };
    const open = document.getElementById('set' + cap + 'DirOpen');
    if (open) open.onclick = () => {
      const dir = setUI.data && setUI.data.dirs ? setUI.data.dirs[key] : '';
      if (dir) window.api.openPath(dir);
    };
    const clear = document.getElementById('set' + cap + 'DirClear');
    if (clear) clear.onclick = async () => {
      await window.api.setConfig({ [key]: '' });
      if (setUI.data && setUI.data.dirs) setUI.data.dirs[key] = '';
      if (typeof syncDirLabel === 'function') syncDirLabel(kind);
      renderSettingsBody();
      setMsg('已恢复为首次保存时询问');
    };
  };
  bindDir('video');
  bindDir('sub');
}

/* ---------------- Agent 与提示音 ---------------- */
const AGENT_SOUND_OPTIONS = [
  ['chime', 'BitComet 经典双音', '清脆金属铃、上扬双音，像下载完成一样明确'],
  ['bell', '水晶单铃', '只叮一声，干净透亮、余音自然'],
  ['marimba', '柔和木琴', '温润木质双音，深夜或安静环境不吵'],
  ['arcade', '轻快三音', '轻快上扬的三连音，多任务并行时辨识度高'],
];

function setHtmlAgent(d) {
  const a = Object.assign({ soundEnabled: true, sound: 'chime', volume: 80, onlyBackground: false, notifyOnError: false, desktopNotify: false, startOnAi: true, maxConcurrent: 3 }, d.cfg.agent || {});
  const cards = AGENT_SOUND_OPTIONS.map(([id, name, desc]) => `
    <div class="set-snd-card${a.sound === id ? ' on' : ''}" data-snd-card="${id}" role="button" tabindex="0">
      <div class="set-snd-head">
        <label class="set-snd-radio"><input type="radio" name="setAgentSoundRadio" value="${id}"${a.sound === id ? ' checked' : ''}><b>${escapeHtml(name)}</b></label>
        <button type="button" class="ghost set-snd-try" data-snd-preview="${id}">试听</button>
      </div>
      <div class="set-snd-desc">${escapeHtml(desc)}</div>
    </div>`).join('');
  const switchRow = (id, title, desc, on) => `
    <div class="set-row">
      <div class="set-row-txt"><b>${escapeHtml(title)}</b><em>${escapeHtml(desc)}</em></div>
      <label class="switch"><input type="checkbox" id="${id}"${on ? ' checked' : ''}><span class="sw-track"><span class="sw-thumb"></span></span></label>
    </div>`;
  return `
    <div class="set-sec-title">Agent 并行与完成提醒 <span class="set-sec-hint">后台 AI 干活全程静音，完成后只响一声</span></div>
    <div class="set-card set-pad">
      ${switchRow('setAgentSoundOn', '完成后响一声', '任何空间里的 AI 任务完成时播放一次提示音；工作过程中绝不发声', a.soundEnabled)}
      <div class="set-snd-grid" id="setAgentSndGrid">${cards}</div>
      <div class="set-row set-vol-row">
        <div class="set-row-txt"><b>提示音音量</b><em>拖动松手可试听当前音量效果</em></div>
        <div class="set-vol-ctl"><input type="range" id="setAgentVol" min="0" max="100" step="5" value="${Number(a.volume)}"><span id="setAgentVolVal">${Number(a.volume)}%</span></div>
      </div>
    </div>
    <div class="set-card">
      ${switchRow('setAgentBgOnly', '仅在我没看该任务现场时响', '正在盯着这个任务的结果页时不响；切去别的页面干活时完成会响', a.onlyBackground)}
      ${switchRow('setAgentErrSound', '任务失败时也提示一声', '默认关闭：失败只在工作台标红，不额外打扰；开启后失败也会响一次并弹卡片', a.notifyOnError)}
      ${switchRow('setAgentDeskNotify', '完成时发 Windows 系统通知', '系统通知本身设为静音（不会重复响系统提示音），点击通知可直接跳到任务现场', a.desktopNotify)}
    </div>
    <div class="set-sec-title">并行与默认界面</div>
    <div class="set-card">
      <div class="set-row">
        <div class="set-row-txt"><b>同时并行的 AI 任务数</b><em>1–6，默认 3；多个任务在各自独立空间同时干活（改动后内置浏览器空闲时自动重启生效）</em></div>
        <div class="set-btnrow"><input type="number" id="setAgentMaxConc" class="set-num" min="1" max="6" step="1" value="${Number(a.maxConcurrent) || 3}"></div>
      </div>
      ${switchRow('setAgentStartOnAi', '启动后默认进入 AI 工作台', '打开 FrameGlean 直接进入 Agent 工作台；关闭则回到「媒体信息」页（左侧工具全部保留）', a.startOnAi)}
    </div>
    <div class="set-card">
      <div class="set-row">
        <div class="set-row-txt"><b>保存并立即生效</b><em id="setAgentHint">调整提示音开关与音量不会重启后台浏览器、不打断正在跑的 AI</em></div>
        <div class="set-btnrow">
          <button class="ghost" id="setAgentPreview" type="button">试听当前音效</button>
          <button class="primary" id="setAgentSave" type="button">保存</button>
        </div>
      </div>
      <div class="set-status" id="setAgentStatus" style="padding:0 18px 12px"></div>
    </div>`;
}

function bindSetAgent() {
  const cur = () => Object.assign({}, (setUI.data && setUI.data.cfg && setUI.data.cfg.agent) || {});
  const collect = () => {
    const sel = document.querySelector('input[name="setAgentSoundRadio"]:checked');
    const clamp = (v, lo, hi, def) => { const n = parseInt(v, 10); return Number.isFinite(n) ? Math.max(lo, Math.min(hi, n)) : def; };
    return {
      ...cur(),
      soundEnabled: !!document.getElementById('setAgentSoundOn')?.checked,
      sound: sel ? sel.value : 'chime',
      volume: clamp(document.getElementById('setAgentVol')?.value, 0, 100, 80),
      onlyBackground: !!document.getElementById('setAgentBgOnly')?.checked,
      notifyOnError: !!document.getElementById('setAgentErrSound')?.checked,
      desktopNotify: !!document.getElementById('setAgentDeskNotify')?.checked,
      maxConcurrent: clamp(document.getElementById('setAgentMaxConc')?.value, 1, 6, 3),
      startOnAi: !!document.getElementById('setAgentStartOnAi')?.checked,
    };
  };
  const playPreview = (id, vol) => {
    const snd = id || collect().sound;
    const v = vol !== undefined ? vol : collect().volume;
    if (window.agentHub && typeof window.agentHub.playSound === 'function') {
      window.agentHub.playSound(snd, v);
    } else if (typeof playAgentSoundFallback === 'function') {
      playAgentSoundFallback(snd, v);
    }
  };

  document.querySelectorAll('#setAgentSndGrid [data-snd-preview]').forEach((b) => {
    b.onclick = (e) => { e.stopPropagation(); playPreview(b.dataset.sndPreview); };
  });
  document.querySelectorAll('#setAgentSndGrid [data-snd-card]').forEach((card) => {
    card.onclick = (e) => {
      if (e.target && e.target.closest && e.target.closest('[data-snd-preview]')) return;
      const id = card.dataset.sndCard;
      const radio = card.querySelector('input[type="radio"]');
      if (radio) radio.checked = true;
      document.querySelectorAll('#setAgentSndGrid [data-snd-card]').forEach((c) => c.classList.toggle('on', c.dataset.sndCard === id));
      playPreview(id); // 点卡片选中即试听，方便挑
    };
  });
  const vol = document.getElementById('setAgentVol');
  const volVal = document.getElementById('setAgentVolVal');
  if (vol) {
    vol.oninput = () => { if (volVal) volVal.textContent = vol.value + '%'; };
    vol.onchange = () => playPreview(undefined, Number(vol.value));
  }
  const prevBtn = document.getElementById('setAgentPreview');
  if (prevBtn) prevBtn.onclick = () => playPreview();
  const saveBtn = document.getElementById('setAgentSave');
  if (saveBtn) saveBtn.onclick = async () => {
    saveBtn.disabled = true;
    const st = document.getElementById('setAgentStatus');
    try {
      const patch = { agent: collect() };
      const r = await window.api.setConfig(patch);
      if (setUI.data && r && r.agent) setUI.data.cfg.agent = r.agent;
      else if (setUI.data) setUI.data.cfg.agent = patch.agent;
      if (window.agentHub && r && r.agent) window.agentHub.cfg = { ...window.agentHub.cfg, ...r.agent };
      if (st) { st.textContent = '已保存并立即生效'; st.classList.remove('err'); }
      setMsg('Agent 与提示音设置已保存');
    } catch (e) {
      if (st) { st.textContent = '保存失败：' + String((e && e.message) || e); st.classList.add('err'); }
    } finally { saveBtn.disabled = false; }
  };
}

/* ---------------- AI 模型 ---------------- */
function setHtmlAi(d) {
  const ai = d.ai || {};
  const presets = (typeof AI_PRESETS === 'object' && AI_PRESETS) || {};
  const presetKeys = ['zhipu', 'deepseek', 'silicon', 'ollama'];
  let active = ai.preset || '';
  if (!active && ai.baseUrl) {
    for (const k of presetKeys) {
      try { if (presets[k] && ai.baseUrl.includes(new URL(presets[k].baseUrl).hostname)) active = k; } catch (_) {}
    }
  }
  const presetBtns = presetKeys.filter((k) => presets[k]).map((k) =>
    `<button class="ghost${active === k ? ' on' : ''}" data-set-preset="${k}" type="button">${escapeHtml(presets[k].label)}</button>`).join('');
  return `
    <div class="set-sec-title">AI 模型 <span class="set-sec-hint">「AI 拆解」与「AI 浏览」共用这套 OpenAI 兼容接口</span></div>
    <div class="set-card set-pad">
      <div class="set-presets" id="setAiPresets">${presetBtns}</div>
      <div class="set-aihint" id="setAiPresetHint">${escapeHtml(active && presets[active] ? presets[active].hint : '点一个预设会自动填好接口地址和模型名，再补 API Key 即可；本地 Ollama 可留空 Key。')}</div>
      <div class="set-grid2">
        <label class="set-field"><span>接口地址</span>
          <input id="setAiBase" type="text" spellcheck="false" placeholder="https://api.deepseek.com/v1" value="${escapeHtml(ai.baseUrl || '')}"></label>
        <label class="set-field"><span>模型名</span>
          <input id="setAiModel" type="text" spellcheck="false" placeholder="deepseek-flash" value="${escapeHtml(ai.model || '')}"></label>
      </div>
      <label class="set-field"><span>API Key <em id="setAiKeyHint">${ai.hasKey ? '已保存 Key ' + escapeHtml(ai.keyHint || '') + '（留空表示不改）' : '仅保存在本机 config.json，不回传界面'}</em></span>
        <span class="set-keyrow">
          <input id="setAiKey" type="password" spellcheck="false" placeholder="留空表示不修改已保存的 Key">
          <button class="linkbtn" id="setAiEye" type="button">${setUI.aiEye ? '隐藏' : '显示'}</button>
        </span>
      </label>
      <div class="set-actions">
        <button class="ghost" id="setAiSave" type="button">保存</button>
        <button class="ghost" id="setAiTest" type="button">测试连通</button>
        <span class="set-status" id="setAiStatus"></span>
      </div>
    </div>
    <div class="set-tip">配置保存后，AI 浏览使用的内置浏览器若处于空闲会自动重启以加载新配置；正在执行的任务不受影响。</div>`;
}

function bindSetAi() {
  const d = setUI.data;
  const ai = d.ai || {};
  const base = document.getElementById('setAiBase');
  const model = document.getElementById('setAiModel');
  const key = document.getElementById('setAiKey');
  const st = document.getElementById('setAiStatus');
  const hint = document.getElementById('setAiPresetHint');
  const presets = AI_PRESETS || {};
  if (!base || !model || !key || !st) return;

  const mark = (k) => {
    document.querySelectorAll('#setAiPresets [data-set-preset]').forEach((b) => b.classList.toggle('on', b.dataset.setPreset === k));
  };
  document.querySelectorAll('#setAiPresets [data-set-preset]').forEach((b) => {
    b.onclick = () => {
      const p = presets[b.dataset.setPreset];
      if (!p) return;
      base.value = p.baseUrl;
      model.value = p.model;
      mark(b.dataset.setPreset);
      if (hint) hint.textContent = p.hint;
      st.textContent = '已选「' + p.label + '」，补 API Key 后点保存';
      st.classList.remove('err');
    };
  });

  const eye = document.getElementById('setAiEye');
  if (eye) eye.onclick = () => {
    setUI.aiEye = key.type === 'password';
    key.type = setUI.aiEye ? 'text' : 'password';
    eye.textContent = setUI.aiEye ? '隐藏' : '显示';
  };

  const saveBtn = document.getElementById('setAiSave');
  if (saveBtn) saveBtn.onclick = async () => {
    const activeBtn = document.querySelector('#setAiPresets [data-set-preset].on');
    const patch = {
      baseUrl: base.value.trim(),
      model: model.value.trim(),
      preset: activeBtn ? activeBtn.dataset.setPreset : '',
    };
    const cleaned = key.value.trim().replace(/[\s\u200b-\u200d\ufeff"'`]/g, '');
    if (cleaned) patch.apiKey = cleaned;
    if (cleaned && /bigmodel/i.test(patch.baseUrl) && !cleaned.includes('.')) {
      if (typeof wbToast === 'function') wbToast('智谱的 Key 中间应该有英文句点，先确认复制完整', true);
    }
    saveBtn.disabled = true;
    try {
      const r = await window.api.aiConfig(patch);
      setUI.data.ai = r;
      key.value = '';
      const kh = document.getElementById('setAiKeyHint');
      if (kh) kh.textContent = r.hasKey ? '已保存 Key ' + (r.keyHint || '') + '（留空表示不改）' : '尚未填写 API Key';
      st.textContent = r.hasKey ? '已保存 · Key ' + (r.keyHint || '') : '已保存（未填 Key）';
      st.classList.remove('err');
      setMsg('AI 模型已保存，AI 拆解与 AI 浏览共用');
    } catch (e) {
      st.textContent = '保存失败：' + String((e && e.message) || e);
      st.classList.add('err');
    } finally { saveBtn.disabled = false; }
  };

  const testBtn = document.getElementById('setAiTest');
  if (testBtn) testBtn.onclick = async () => {
    st.textContent = '测试中…';
    st.classList.remove('err');
    testBtn.disabled = true;
    try {
      const override = { baseUrl: base.value.trim(), model: model.value.trim() };
      const typed = key.value.trim().replace(/[\s\u200b-\u200d\ufeff"'`]/g, '');
      if (typed) override.apiKey = typed;
      const r = await window.api.aiChat({
        system: '只回答一个词，不要标点。',
        user: '说「通」',
        maxTokens: 32,
        timeoutMs: 30000,
        override,
      });
      st.textContent = r.ok ? `连通正常 · ${r.model || ''} · 返回「${String(r.text || '').slice(0, 12)}」` : '失败：' + (r.error || '未知错误');
      st.classList.toggle('err', !r.ok);
    } catch (e) {
      st.textContent = '失败：' + String((e && e.message) || e);
      st.classList.add('err');
    } finally { testBtn.disabled = false; }
  };
}

/* ---------------- 链接解析 ---------------- */
function setHtmlParse(d) {
  return `
    <div class="set-sec-title">链接解析 <span class="set-sec-hint">内置规则 + yt-dlp 之外的自定义解析服务</span></div>
    <div class="set-card set-pad">
      <label class="set-field"><span>自定义解析服务地址<em>留空 = 不启用；内置规则与 yt-dlp 仍照常工作</em></span>
        <input id="setParseEndpoint" type="text" spellcheck="false" placeholder="https://example.com/api?url={url}" value="${escapeHtml(d.cfg.customEndpoint || '')}">
      </label>
      <div class="set-actions">
        <button class="ghost" id="setParseSave" type="button">保存</button>
        <span class="set-status" id="setParseStatus"></span>
      </div>
    </div>
    <div class="set-tip">仅影响「链接提取」：内置规则与 yt-dlp 都没命中时，才会把链接交给这个自定义服务。</div>`;
}

function bindSetParse() {
  const inp = document.getElementById('setParseEndpoint');
  const btn = document.getElementById('setParseSave');
  const st = document.getElementById('setParseStatus');
  if (!inp || !btn) return;
  btn.onclick = async () => {
    const val = inp.value.trim();
    const r = await window.api.setConfig({ customEndpoint: val });
    if (setUI.data && r) setUI.data.cfg.customEndpoint = val;
    if (st) st.textContent = r && r.ok === false ? '保存失败' : (val ? '已保存 · 自定义解析服务已启用' : '已保存 · 已关闭自定义解析服务');
    setMsg(val ? '自定义解析服务已保存' : '自定义解析服务已清空');
  };
}

/* ---------------- 下载与预览 ---------------- */
function setHtmlDownload(d) {
  const dl = d.cfg.download || { maxThreads: 16, startThreads: 6, chunkKB: 0, autoExpand: true };
  const pv = d.cfg.preview || { channel: 'auto' };
  const chunkOpts = [[0, '自动（按线程数反推）'], [256, '256 KB'], [512, '512 KB'], [1024, '1 MB'], [2048, '2 MB'], [4096, '4 MB'], [8192, '8 MB']];
  const chOpts = [['auto', '自动（本地合流优先）'], ['merge', '本地合流（单流合一）'], ['dual', '双流从属同步（音频跟随视频）'], ['proxy', '直连代理（仅单文件/HLS）']];
  return `
    <div class="set-sec-title">下载与预览 <span class="set-sec-hint">多线程 Range 下载与远程预览通道</span></div>
    <div class="set-card set-pad">
      <div class="set-grid3">
        <label class="set-field"><span>最大下载线程数<em>1–32</em></span>
          <input id="setDlMax" type="number" min="1" max="32" step="1" value="${Number(dl.maxThreads) || 16}"></label>
        <label class="set-field"><span>起始线程数<em>不超过最大线程数</em></span>
          <input id="setDlStart" type="number" min="1" max="32" step="1" value="${Number(dl.startThreads) || 6}"></label>
        <label class="set-field"><span>分片大小</span>
          <select id="setDlChunk">${chunkOpts.map(([v, t]) => `<option value="${v}"${Number(dl.chunkKB || 0) === v ? ' selected' : ''}>${t}</option>`).join('')}</select></label>
      </div>
      <div class="set-grid2">
        <label class="set-field"><span>预览通道</span>
          <select id="setPvChannel">${chOpts.map(([v, t]) => `<option value="${v}"${(pv.channel || 'auto') === v ? ' selected' : ''}>${t}</option>`).join('')}</select></label>
        <label class="set-check"><input id="setDlAuto" type="checkbox" ${dl.autoExpand !== false ? 'checked' : ''}><span>慢速自动扩容（封顶最大线程数）</span></label>
      </div>
      <div class="set-actions">
        <button class="ghost" id="setDlSave" type="button">保存</button>
        <span class="set-status" id="setDlStatus"></span>
      </div>
    </div>
    <div class="set-tip">线程数直接作为下载并发连接数（1–32）；预览「自动」= 本地合流 → 双流从属同步 → 直连代理。保存后立即生效。</div>`;
}

function bindSetDownload() {
  const btn = document.getElementById('setDlSave');
  const st = document.getElementById('setDlStatus');
  if (!btn) return;
  btn.onclick = async () => {
    const clamp = (v, lo, hi, dflt) => {
      const n = Number(v);
      if (!Number.isFinite(n)) return dflt;
      return Math.max(lo, Math.min(hi, Math.round(n)));
    };
    const maxThreads = clamp(document.getElementById('setDlMax').value, 1, 32, 16);
    const startThreads = Math.min(maxThreads, clamp(document.getElementById('setDlStart').value, 1, 32, 6));
    const chunkKB = Number(document.getElementById('setDlChunk').value) || 0;
    const autoExpand = document.getElementById('setDlAuto').checked;
    const channel = document.getElementById('setPvChannel').value;
    const r = await window.api.setConfig({ download: { maxThreads, startThreads, chunkKB, autoExpand }, preview: { channel } });
    if (r && r.ok !== false) {
      if (setUI.data) {
        setUI.data.cfg.download = r.download || { maxThreads, startThreads, chunkKB, autoExpand };
        setUI.data.cfg.preview = r.preview || { channel };
      }
      if (typeof state === 'object' && state && state.av) {
        state.av.download = (r && r.download) || { maxThreads, startThreads, chunkKB, autoExpand };
        state.av.preview = (r && r.preview) || { channel };
      }
      document.getElementById('setDlMax').value = maxThreads;
      document.getElementById('setDlStart').value = startThreads;
      if (st) st.textContent = `已保存 · 线程 1–${maxThreads}（起始 ${startThreads}）`;
      setMsg('下载与预览设置已保存');
    } else if (st) {
      st.textContent = '保存失败：' + ((r && r.error) || '未知错误');
      st.classList.add('err');
    }
  };
}

/* ---------------- 内置浏览器与视觉 ---------------- */
function setHtmlBrowser(d) {
  const v = (d.cfg && d.cfg.vision) || {};
  const ag = (d.cfg && d.cfg.agent) || {};
  return `
    <div class="set-sec-title">内置浏览器与视觉模型 <span class="set-sec-hint">爆款库采集读图用；不配置则退回页面文本提取</span></div>
    <div class="set-card set-pad">
      <div class="set-grid2">
        <label class="set-field"><span>浏览器程序路径<em>留空 = 自动寻找系统 Chrome / Edge（含用户目录与 Scoop 安装）</em></span>
          <input id="setChromePath" type="text" spellcheck="false" placeholder="…\\Google\\Chrome\\Application\\chrome.exe" value="${escapeHtml(ag.chromePath || '')}"></label>
        <div class="set-field" style="justify-content:flex-end"><span>&nbsp;</span>
          <div class="set-actions" style="margin:0">
            <button class="ghost" id="setChromePick" type="button">浏览…</button>
            <button class="ghost" id="setChromeClear" type="button">清空自动</button>
          </div>
        </div>
      </div>
      <div class="set-tip">本应用内置的是 playwright-core 驱动，未捆绑浏览器内核，默认复用本机 Chrome / Edge（不增加安装包体积）。若在没有 Chrome/Edge 或浏览器装在非标准目录的电脑上提示找不到浏览器，请安装 Chrome 或在此用「浏览…」选中 chrome.exe / msedge.exe 后保存。</div>
    </div>
    <div class="set-card set-pad">
      <div class="set-grid2">
        <label class="set-field"><span>视觉模型地址<em>OpenAI 兼容 /v1 多模态接口</em></span>
          <input id="setVBase" type="text" spellcheck="false" placeholder="http://127.0.0.1:8081/v1" value="${escapeHtml(v.baseUrl || '')}"></label>
        <label class="set-field"><span>模型名</span>
          <input id="setVModel" type="text" spellcheck="false" placeholder="emerge-vl" value="${escapeHtml(v.model || '')}"></label>
      </div>
      <div class="set-grid2">
        <label class="set-field"><span>llama-server 可执行文件<em>留空 = 复用侧车 .env 内的设置</em></span>
          <input id="setVServer" type="text" spellcheck="false" placeholder="…\\llama.cpp\\cuda\\llama-server.exe" value="${escapeHtml(v.server || '')}"></label>
        <label class="set-field"><span>模型文件（.gguf）</span>
          <input id="setVModelPath" type="text" spellcheck="false" placeholder="…Q4_K_M.gguf" value="${escapeHtml(v.modelPath || '')}"></label>
      </div>
      <label class="set-field"><span>mmproj 视觉投影文件</span>
        <input id="setVMmproj" type="text" spellcheck="false" placeholder="…mmproj-Q8_0.gguf" value="${escapeHtml(v.mmprojPath || '')}"></label>
      <div class="set-grid3">
        <label class="set-field"><span>服务端口</span>
          <input id="setVPort" type="number" min="1" max="65535" step="1" value="${Number(v.port) || 8081}"></label>
        <label class="set-field"><span>GPU 层数</span>
          <input id="setVGpu" type="number" min="0" max="999" step="1" value="${v.gpuLayers == null ? 99 : Number(v.gpuLayers)}"></label>
        <label class="set-field"><span>上下文长度</span>
          <input id="setVCtx" type="number" min="256" max="262144" step="256" value="${Number(v.ctxSize) || 8192}"></label>
      </div>
      <div class="set-grid2">
        <label class="set-field"><span>超时（毫秒）</span>
          <input id="setVTimeout" type="number" min="5000" max="600000" step="1000" value="${Number(v.timeoutMs) || 120000}"></label>
        <label class="set-check"><input id="setVAuto" type="checkbox" ${v.autostart !== false ? 'checked' : ''}><span>需要视觉分析时自动拉起本地模型服务</span></label>
      </div>
      <div class="set-actions">
        <button class="ghost" id="setVSave" type="button">保存</button>
        <span class="set-status" id="setVStatus"></span>
      </div>
    </div>
    <div class="set-tip">这些是「内置浏览器采集」读图用的本地视觉模型参数（写入 config.json 的 vision）。保存后内置浏览器侧车空闲时会自动重启，下次采集生效。</div>`;
}

function bindSetBrowser() {
  const btn = document.getElementById('setVSave');
  const st = document.getElementById('setVStatus');
  if (!btn) return;
  const chromeInput = document.getElementById('setChromePath');
  const pickBtn = document.getElementById('setChromePick');
  const clearBtn = document.getElementById('setChromeClear');
  if (pickBtn && chromeInput) {
    pickBtn.onclick = async () => {
      const p = await window.api.openBrowserExe();
      if (p) chromeInput.value = p;
    };
  }
  if (clearBtn && chromeInput) clearBtn.onclick = () => { chromeInput.value = ''; };
  btn.onclick = async () => {
    const vision = {
      baseUrl: document.getElementById('setVBase').value.trim(),
      model: document.getElementById('setVModel').value.trim(),
      server: document.getElementById('setVServer').value.trim(),
      modelPath: document.getElementById('setVModelPath').value.trim(),
      mmprojPath: document.getElementById('setVMmproj').value.trim(),
      port: Number(document.getElementById('setVPort').value) || 8081,
      gpuLayers: Number(document.getElementById('setVGpu').value),
      ctxSize: Number(document.getElementById('setVCtx').value) || 8192,
      timeoutMs: Number(document.getElementById('setVTimeout').value) || 120000,
      autostart: document.getElementById('setVAuto').checked,
    };
    const prevAgent = (setUI.data && setUI.data.cfg && setUI.data.cfg.agent) || {};
    const agent = { ...prevAgent, chromePath: (chromeInput ? chromeInput.value : '').trim() };
    const r = await window.api.setConfig({ vision, agent });
    if (r && r.ok !== false) {
      if (setUI.data) {
        setUI.data.cfg.vision = r.vision || vision;
        setUI.data.cfg.agent = r.agent || agent;
      }
      if (st) { st.textContent = '已保存'; st.classList.remove('err'); }
      setMsg('内置浏览器与视觉模型设置已保存');
    } else if (st) {
      st.textContent = '保存失败：' + ((r && r.error) || '未知错误');
      st.classList.add('err');
    }
  };
}

/* ---------------- 环境与路径 ---------------- */
function setHtmlEnv(d) {
  const i = d.info || {};
  const rows = [
    ['应用版本', i.appVersion ? 'v' + i.appVersion : '—'],
    ['ffmpeg', i.ffmpeg || '—', true],
    ['ffmpeg 版本', i.version || '—'],
    ['ffprobe', i.ffprobe || '—', true],
    ['yt-dlp', i.ytdlp ? (i.ytdlpPath || '已内置') : '未内置（在线更新里可安装）', true],
    ['数据目录', i.userData || '—', true],
  ].map(([k, v, copy]) => `
    <div class="set-row">
      <div class="set-row-txt"><b>${escapeHtml(k)}</b><em class="set-path">${escapeHtml(String(v))}</em></div>
      ${copy && v && v !== '—' ? `<button class="ghost set-copy" type="button" data-copy="${escapeHtml(String(v))}">复制</button>` : ''}
    </div>`).join('');

  const root = (d.wb && d.wb.root) || '';
  return `
    <div class="set-sec-title">环境与路径 <span class="set-sec-hint">只读诊断信息；原先显示在标题栏的 ffmpeg 路径已移到这里</span></div>
    <div class="set-card">${rows}</div>
    <div class="set-sec-title">内容工作台目录</div>
    <div class="set-card">
      <div class="set-row">
        <div class="set-row-txt"><b>保存位置</b><em class="set-path">${escapeHtml(root || '（尚未设置）')}</em></div>
        <div class="set-btnrow">
          <button class="ghost" id="setWbPick" type="button">更换位置</button>
          <button class="ghost" id="setWbOpen" type="button">打开文件夹</button>
        </div>
      </div>
    </div>
    <div class="set-tip">内置浏览器组件随应用内置，仅监听本机随机端口（127.0.0.1），不对外暴露。</div>`;
}

function setCopyText(txt, btn) {
  const done = () => {
    if (!btn) return;
    const old = btn.textContent;
    btn.textContent = '已复制';
    setTimeout(() => { btn.textContent = old; }, 1200);
  };
  const fallback = () => {
    try {
      const ta = document.createElement('textarea');
      ta.value = txt;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      const ok = document.execCommand('copy');
      document.body.removeChild(ta);
      if (ok) done();
      else if (typeof wbToast === 'function') wbToast('复制失败，请手动选择复制', true);
    } catch (_) {
      if (typeof wbToast === 'function') wbToast('复制失败', true);
    }
  };
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard.writeText(txt).then(done).catch(fallback);
  } else fallback();
}

function bindSetEnv() {
  document.querySelectorAll('#setContent [data-copy]').forEach((b) => {
    b.onclick = () => setCopyText(b.dataset.copy || '', b);
  });
  const pick = document.getElementById('setWbPick');
  if (pick) pick.onclick = async () => {
    const r = await window.api.wbPick();
    if (!r || !r.ok) return;
    if (setUI.data) setUI.data.wb = { root: r.root, state: r.state };
    if (typeof wbUI === 'object' && wbUI) { wbUI.root = r.root; wbUI.data = r.state; }
    renderSettingsBody();
    setMsg('内容工作台目录已更新');
    if (typeof state === 'object' && state && typeof state.tool === 'string' && state.tool.indexOf('wb-') === 0 && typeof renderForm === 'function') renderForm();
  };
  const open = document.getElementById('setWbOpen');
  if (open) open.onclick = async () => {
    const r = await window.api.wbOpen();
    if (r && r.root && setUI.data && setUI.data.wb) setUI.data.wb.root = r.root;
  };
}

/* DOM 就绪即可绑定入口按钮（脚本位于 body 末尾，此时标题栏/侧栏已解析） */
bindSettingsUI();
