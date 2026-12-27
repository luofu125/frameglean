# Changelog

## v2.2.2（2026-12-27）— 内置浏览器懒启动、浏览器路径可配置与报错根因可读化

针对在未安装 Chrome / Edge（或浏览器装在非标准目录）的电脑上，AI 工作台红屏提示「内置浏览器侧车启动失败（退出码 1）：… npx playwright install …」的问题做根因修复。**设计保持不变：内置包只含 `playwright-core` 驱动、不捆绑浏览器内核**（避免安装包额外增大 100MB 以上，并复用用户本机 Chrome 登录态），本版修复的是「找不到浏览器时的容错、查找与报错方式」。**本版已推送 GitHub 并以 `v2.2.2` Latest 发布**（Windows 正式版；Android v2.4.0 保持 Pre-release）。

### 修复与改进

- **侧车懒启动浏览器（不再因浏览器缺失而整站崩溃退出）**：`ChromiumRuntime.init()` 原先在侧车进程启动时同步 `ensureBrowser()` 强拉浏览器，一旦本机没有可用 Chrome/Edge 或路径损坏，`startApp` 抛错直接导致侧车 `process.exit(1)`，把爆款库采集和设置接口也一起拖垮。现改为启动阶段只探测预期路径、不拉起浏览器；首次真正创建空间或执行动作时才调用已有的 `ensureBrowser()`。即使浏览器不可用，侧车 HTTP 服务、`/healthz`、空间列表与采集接口依然正常可用，浏览器错误只以 JSON 错误返回给当前操作。
- **浏览器路径支持手动指定（`CHROME_PATH`）**：
  - 设置页「内置浏览器与视觉」顶部新增「浏览器程序路径」输入框与「浏览…」（原生文件选择对话框，新增 `dialog:openBrowserExe` IPC）/「清空自动」按钮，写入 `config.json` 的 `agent.chromePath`。
  - `normAgent` 增加 `chromePath` 归一化；`buildSidecarEnv` 将其映射为侧车 `CHROME_PATH` 环境变量（`findChromeExecutable` 第一优先级候选）；`config:set` 在浏览器路径变更时同样触发侧车空闲自动重启。
  - `findChromeExecutable` 在标准路径基础上补充纯文件检查的 Scoop 用户级真实可执行文件路径（不通过拉起 `reg.exe` 等外部子进程查注册表，零额外进程开销）。
- **报错完整可读，不再只露出框线和 `npx playwright install`**：
  - 侧车 `explainBrowserLaunchError` 把 Playwright 原始大段 `╔═══╗` 错误框整理成简洁中文说明（说明内置包不含浏览器内核、去哪指定 chrome.exe 路径、或安装 Chrome/Edge），并保留 Playwright 实际查找的 `Executable doesn't exist at …` 路径，若用户配置了不存在的路径也明确指出。
  - 宿主 `emerge-process.js` 改为按完整行缓冲读取 stdout/stderr（消除跨 chunk 半行碎片），并在子进程退出时最多等 200ms 或等 `'close'` 事件收齐 stderr 末尾再生成摘要（修复 `'exit'` 早于 stdio 到达导致根因行丢失的竞态）；新增 `summarizeSidecarLines` 过滤装饰框线、优先前置根因行与中文缺浏览器说明，正向截断替代原先切掉首行的 `.slice(-400)`。Playwright 缺内核横幅的固定尾行（`npx playwright install`、`Looks like Playwright was just installed…`、`<3 Playwright Team`）会从摘要中剔除，避免噪声盖住根因。

### 验证

- 新增侧车单测 `browser-lazy.test.mjs`（懒启动 init 不拉起浏览器、显式路径优先与过滤、错误中文化不残留框线）；涌现浏览器 `npm test` **36/36**，真实 Chrome `test:e2e` **11/11**、`test:spaces` **2/2**。
- 新增宿主单测与实时测试 `sidecar-browser-lazy.test.js`：用「存在但不可执行的假 chrome.exe」作为 `CHROME_PATH` 拉起真实侧车，验证 `/healthz` 与 `/api/spaces` 正常、`POST /api/spaces` 返回浏览器错误 JSON 后 `/healthz` 依然健康且进程不退出；并测试 `summarizeSidecarLines` 摘要、`agent.chromePath → CHROME_PATH` 映射与更新后的 `window.api` 契约快照。宿主 `npm test` **29/29**，镜像哈希 **28 项一致**。
- 真实 Electron 开发版设置页冒烟：浏览器路径输入框/浏览…/清空自动渲染正常，`agent.chromePath` 保存、清空、重开页签回填与中英文切换均通过。

### 发布物（GitHub `v2.2.2` Latest）

- `FrameGlean-2.2.2-windows-amd64-setup.exe`：228,924,027 B，SHA-256 `c2f96f79b38834d879f20383f2c51d01278449ad5fc2f5f669dc513b13946164`
- `FrameGlean-2.2.2-windows-amd64-portable.zip`：294,677,422 B（185 项），SHA-256 `e735bc024e3a7443d7aa92996659c47dfc61b6dc62e205ed7014fc73099a6537`
- `FrameGlean-2.2.2-SHA256SUMS`（217 B，`sha256sum -c` 两项 OK）；本地备份在 `E:\涌现\发布\`，旧 `v2.2.1` / `v2.2.0` 产物未改动。

---

## v2.4.0（Android · 2026-12-27）— 功能对齐补课 + Horizon 资讯雷达 + 轻量 AI 工作台（Android 预发布）

按《手机版开源发布-项目计划书》DEC-01～DEC-13 与本轮确认的合并范围，将原计划的 v2.4.0 对齐补课（DEC-06/07/08）与 Horizon 轻量雷达（DEC-03/09/12）合并交付为一个 Android 版本，并补上预览下载设置、应用内 APK 更新与轻量 AI 工作台。**本版已推送 GitHub 并以 Pre-release 发布**（因桌面版为 `v2.2.1`、`v2.4.0` 无同名 Windows 安装包，保持预发布以保护 Windows 自更新的 `releases/latest`）；Windows 正式版 `releases/latest` 为 **`v2.2.1`**，Android 上一预发布 `v2.3.0` 保留未动。

### 新增

- **OpenAI 兼容 AI 配置（DEC-06）**：`设置 → AI 模型`（或抽屉「关于 → 设置」）提供智谱 `glm-4.7-flash`、DeepSeek `deepseek-flash`、硅基流动 `Qwen/Qwen2.5-7B-Instruct`、本机 Ollama `qwen2.5:7b` 四个预设（模型名与桌面 `AI_PRESETS` 一致）；Key 单独存放在应用私有 `SharedPreferences("ai_local_only")`（`allowBackup=false` 不进云备份），界面只显示掩码提示、不回显明文，支持「留空保留原 Key / 显式清除 Key」，测试连通直接用当前表单参数（不依赖先保存）。请求协议与桌面 `aiChat` 一致（`bigmodel.cn` 自动带 `thinking.type=disabled` 关闭思考、`reasoning_content` 兜底、401/403/404 中文英文排查提示）。
- **工作台 AI 拆解**：爆款编辑页接入 `AiClient.decompose`，使用与桌面相同的拆解提示词与 `parseFive` 解析（支持 `①~⑤` 与 `1. 2.` 两种格式），回填结论/人群/场景/框架/风格五栏并提示截断情况；保留原「复制提示词」离线兜底。
- **Horizon 轻量资讯雷达（DEC-03/09/12）**：抽屉「AI → 资讯雷达」。支持 RSS（默认阮一峰/少数派/Solidot，可编辑自定义 RSS 列表）、Google News RSS（关键词可改）、Hacker News（Algolia 免费 API）、GitHub Trending 四源并发抓取，单源失败不拖垮全局。跨源轮询交织、规范化 URL 与标题双重去重，用 JDK SAX（禁用 DOCTYPE/外部实体防 XXE）解析 XML。OpenAI 兼容模型只负责打分与点评（严格 JSON、忽略模型编造的 ID），Markdown 链接由本地用真实抓取地址拼装；无 Key 或 AI 失败自动回退为可读的「去重聚合简报」。简报以 `yyyy-MM-dd.md` 存于应用私有目录，App 内按日期阅读、复制全文与系统分享（`allowBackup=false` 且不引第三方依赖）。
- **轻量 AI 工作台（本机 WebView，不内嵌 Node 侧车）**：抽屉「AI → AI 工作台」。用已配置的 OpenAI 兼容模型驱动 App 内 WebView 完成 `open_url / click / fill / scroll / press / back / wait / ask_user / finish` 动作；限制只允许 `http/https` URL（拦截 `javascript:` / `file:` 等），限制历史长度并保证 user/assistant 严格交替。提供分步思考/动作/截图轨迹、最终答案复制、后台运行（切去其他工具页任务继续跑）、「我接管」（运行中模型返回后不再抢执行动作，可直接在 WebView 上操作或用焦点输入条输入中文）与「交还 AI 继续干（带人工备注）」。
- **下载与预览设置 / 三通道预览**：支持最大线程 1–32、起始线程、分片大小（自动 / 64KB 以上档位）与慢速自动扩容开关（`Transfer` 按桌面 `downloader.js` 分片公式、原子游标抢块、3 次重试回滚进度与 2s 速度监控扩容）；预览支持「自动 / 双流从属同步（视频主时钟 + 音频跟随调速/定位）/ 单流直连」三个通道（基于系统 `VideoView` 与 `MediaPlayer`，失败自动回退单流）；`m3u8` 链接下载改用 ffmpeg-kit `-c copy` 转封装为 MP4（不存几 KB 的播放列表文本）；链接解析结果支持一键存入爆款库与复制直链。
- **应用内下载与安装 APK 更新**：查询 GitHub `/releases` 列表（含预发布）并筛选带 Android arm64 APK 的最新版本（修复原先查 `releases/latest` 只能看到 Windows 正式版的问题），下载时核对 `SHA256SUMS`，经 `FileProvider` 调起系统安装；未授予「安装未知应用」权限时跳转系统授权页并提示授权后重试安装。同时保留「前往发布页」。
- **字幕翻译与导出**：文案提取后可调用 AI 批量翻译为中文/英文（分块 25 行、强校验条数），双语显示并支持导出与桌面一致的 SRT（`<原文件名>.srt`）和时间轴纯文本（`<原文件名>.txt`，格式 `【HH:MM:SS,mmm - ...】`，对应桌面 `asr.toPlainText`）。

### 对齐与修复（DEC-07 / DEC-08）

- **ffmpeg 输出规格与文件命名（DEC-07）**：`MediaPlan` 逐项对齐桌面 `TOOLS.build` 的编码器、`-preset medium`、CRF（压缩档位 medium 23 / high 20 / low 28，medium 下非默认 CRF 优先）、分辨率（`keep` 不额外加 scale）、音频码率（默认 `192k` 等）与 `-c:a copy`（旋转/去水印/文字保留原音轨，混音增加原声音量 `oriVol` 并采用 `amix` 同源滤镜参数）。输出文件名改为与桌面一致的 `${原文件名base}${suffix}.${ext}`（多帧含 `%04d`）。唯一平台实现差异：`添加文字` 仍用 Android 系统字体绘制透明 PNG 叠加（避免 Android ffmpeg 无 fontconfig 导致中文字体渲染失败），位置/字号/阴影与桌面 drawtext 语义一致。
- **链接解析加固（DEC-08）**：
  - 修复 `b23.tv` 短链未展开就去匹配 `BV/av` 必然失败的问题，并支持多 P 分集 `?p=N`；
  - 抖音内置解析扩为 3 路策略（`iesdouyin` share `_ROUTER_DATA` → `www.douyin.com/video` `RENDER_DATA` → `iteminfo` API），失败后可一键走 WebView 网页截流或自定义解析服务；
  - 自定义解析服务与桌面 `resolveViaCustom` 同协议（`?url=`/`&url=` 拼接、JSON 直链打分 `pickDirectUrl` 与 `pickTitle`、纯文本链接提取）；
  - 通用网页解析修复 `<meta content=... property=...>` 属性顺序不匹配与 `./` 相对路径不解析的问题；
  - 直链识别支持 `mime_type=video*`（无扩展名的抖音 CDN 地址），解析结果中的 `http://` 统一升级为 `https://`（避免 Android 默认禁明文策略导致无法下载/播放），内置结果带 5 分钟 LRU 缓存（改自定义解析服务自动清缓存）；
  - 抖音/B站/直链失败原因全部本地化展示，网页截流 WebView 退出时正确销毁防内存泄漏。
- **网络明文策略**：`networkSecurityConfig` 默认禁公网明文 HTTP，仅放行 `127.0.0.1` / `localhost` / `10.0.2.2` 供本机 Ollama `http://127.0.0.1:11434/v1` 使用；局域网 HTTP 服务请自行用 HTTPS 或端口转发。
- **界面与许可约束**：保持首页 4 页签不变（DEC-05），新功能入口放在抽屉的「AI」与「关于」分组；视觉继续沿用 `#171310 / #292522 / #CE8B59` 铜色暗色 token（DEC-11）；中英文字符串键严格 479 对 479 一致。继续沿用现有 `android/` 工程，未合入任何 originax 旧包代码（DEC-01/02）。

### 测试与产物（本机实测）

- `fgtest`：**76/76 通过**（原有 30 + 新增 46：AI 协议与解析、自定义解析/抖音/B站规则与缓存、Range 并行重试字节级一致、Horizon XML/JSON/HTML/XXE/评分映射与回退、Agent 状态机/暂停时机/接管续跑/安全 URL/HTTP 端到端、预览同步规则、SHA256 下载校验、AppSettings 私密 Key 往返、Robolectric 新页面渲染与抽屉路由）。
- Horizon 真实联网冒烟（`FG_LIVE_NET=1`）：四源真实抓取 **105 条去重条目、0 数据源错误**。
- `fgbuild assembleRelease`（含 `lintVitalRelease`）通过；APK 经 `apksigner verify`、`zipalign -c 4`、`aapt2 dump badging` 验证：`versionCode 20400` / `versionName 2.4.0`、`minSdk 26`、`targetSdk 35`、`arm64-v8a`；签名证书 SHA-256 与已发布 v2.3.0 完全一致（`fedf2d79…52cd73`，可直接覆盖安装）。
- 产物：`FrameGlean-2.4.0-android-arm64.apk`（113,278,598 B，SHA-256 `6a53365862519b430b0b76b8b8a4d985efbfb33a6a32577b3d22b325fd0eb29e`）与 `FrameGlean-2.4.0-SHA256SUMS`。
- 未验证：本机模拟器无硬件加速无法运行，**真机安装、真实抖音/B站风控解析、真实公网大模型 Key 调用仍待真机验收**；yt-dlp Python 内嵌按 DEC-08 仍未做。
- 版本与更新注意：Android `v2.4.0` 若在 GitHub 以 **pre-release** 发布，Windows 自动更新不受影响；App 内「检查更新」也已支持从预发布列表中找到 Android APK。

## v2.2.1（2026-12-27）— 内置采集与 Agent 工作台正式发版 + 侧车封层与契约护栏

这是 v2.2.0 之后 Windows 端的**首个正式新版本**。它汇总了 2026-12-27 已在本地完成但未发新版的维护更新（内置浏览器采集侧车、远程预览三通道与下载线程设置、统一设置、AI 工作台与 Agent 优先形态、ego(lite) 窗口切换与接管、完成提示音），并完成侧车桥分层解耦、打包配置解耦与真实链路回归验证。Android 端仍为独立迭代的 `v2.3.0` 预发布 / 后续版本，本版不含 Android APK。

### 汇总自 12-27 本地维护更新（相对已发布的 v2.2.0）

- **内置浏览器采集**：链接提取「存入爆款库」与爆款库详情自动拉起内置采集侧车（系统 Chrome/Edge 无头 + 持久 Profile + 本地视觉模型读图），回填作者/赞/评/藏/转/文案（只补空值，不覆盖手填）；登录弹窗先自动点 × 关闭，关不掉再展示放大二维码扫码。
- **远程预览与下载设置**：默认「本地合流」（MSE 双轨同挂一个 `<video>`，单时钟音画同步）→ 拖到未缓冲区间切「双流从属同步」→ 单文件/HLS「直连代理」；下载线程 1–32、起始线程、分片大小与慢速自动扩容可调。
- **AI 工作台（Agent 优先）与统一设置**：默认首页 AI 工作台，右上角 `ego(lite)` 空间切换器，支持人工接管截图点击/中文输入并交还原空间续跑、保留结果窗口、后台并行静音与 4 种原创完成提示音（只响一声）；左侧栏底部 15px 大号「设置」含 7 个页签；标题栏 ffmpeg 路径移入「环境与路径」；打包安装包侧车 `.env` 自动去除打包机视觉模型绝对路径。

### 本轮架构解耦与加固（分层封层）

- **侧车桥门面分层**：`emerge.js` 改为纯组合门面（保留全部 19 个业务方法、可观测属性、`restartIfIdle` 与 `stop`）；进程定位/拉起/防双开/健康检查/进程树清理在 `src/bridge/emerge-process.js`（`SidecarProcess`），HTTP 契约、路径编码、相对地址转绝对地址在 `src/bridge/emerge-client.js`（`EmergeApiClient`），宿主→侧车环境变量映射在 `src/bridge/emerge-env.js`。
- **纯函数配置归一化**：`normAgent` / `normDownload` / `normPreview` / `normVision` / `downloadOptsFromConfig` 抽离到 `src/config/normalize.js`（不依赖 Electron / fs / 子进程），`main.js` 统一引用。
- **HTTP 传输与页面对象解耦（侧车侧）**：涌现浏览器空间用例收拢到侧车 `src/application/space-control.mjs` 与共享 `src/errors.mjs`（`HttpError` 由 `manager.mjs` 兼容重导出），HTTP 路由层只解析参数与写响应。

### 本轮修复的问题

- **视觉配置保存丢字段**：`normVision` 原先丢弃 `extraArgs`（`VISION_EXTRA_ARGS`）、`cacheType`（`VISION_CACHE_TYPE`）、`threads`（`VISION_THREADS`），导致 `config:set` 往返后这三项被清空；现已补齐并与 `VISION_ENV_MAP` 键集合一一对应（`threads` 夹取 0–256 整数，`extraArgs`/`cacheType` 空字符串不注入）。
- **`MUTE_AUDIO` 环境变量空挂**：宿主桥固定注入 `MUTE_AUDIO=1`，但侧车 `config.mjs` 原先未读取该变量（仅靠硬编码 `--mute-audio`）。现侧车新增 `config.muteAudio`（默认 `true` 保持原行为），Chromium 与采集启动参数按 `muteAudio` 决定是否附加 `--mute-audio`，环境契约真正生效。
- **并发数非整数穿透**：`MAX_CONCURRENT_RUNS` 对小数（如 `2.7`）原先不做取整直接传 `'2.7'`，现四舍五入为整数并夹取 1–6（非法/0 回退 3 的原有语义不变）。
- **侧车镜像只覆盖不清理**：旧 `sync-emerge.js` 不删除源仓已移除的文件，可能在 `emerge-browser/` 残留已废弃模块。现在同步会精准清理镜像 `src/`、`public/` 中的陈旧文件与空目录，并在同步后做 SHA-256 全量校验（失败即报错，不带着漂移镜像继续跑或打包）。
- **测试脚本吞失败退出码**：侧车 `test-host/frameglean-login-ui.mjs` 原先在 `finally` 无条件 `process.exit(0)`，断言失败也返回成功；现失败返回非零退出码，并验证关闭宿主后本地 llama-server 进程已退出。

### 测试、打包与发布护栏

- **镜像一致性守卫**：新增 `npm run verify:emerge`（`_pkg/verify-emerge.js`），并挂到 `npm test` 的 `pretest` 钩子；`pack.js` 打包前强制同步并校验镜像一致。
- **契约与导出护栏测试**：新增 preload↔main IPC 通道双向一致性与 19 个 `emerge:*` 白名单快照、`window.api` 键快照、`EmergeBridge` 门面 19 方法委托与属性面、`VISION_ENV_MAP`/`buildSidecarEnv` ↔ 侧车 `config.mjs` 环境键消费契约、镜像同步/哈希/`pack.js` `.env` 清洗测试，以及拉起真实侧车子进程的实时契约测试（覆盖 AI/空间/采集响应信封、400/404 状态透传、截图 PNG 落盘、`stop()` 进程树退出）。
- **打包脚本收敛**：`npm run dist` 改为直接执行 `node _pkg/pack.js`（原先调根目录未安装的 `electron-packager` CLI 且写死 `--app-version=2.2.0`，不同步侧车也不清洗 `.env`）。`pack.js` 的 `appVersion` 统一读取 `package.json` 的 `version`（`make-zip.py` 与 `installer.nsi` 同步到 v2.2.1）；`pack.js` 支持被 `require` 而不执行副作用（导出 `main` / `sanitizePackagedVisionEnv` 供测试），并排除 `test/` 目录进 asar；`_pkg/make-zip.py` 支持可选输出路径参数或 `FG_RELEASE_DIR` 环境变量（默认输出 `E:\涌现\发布\FrameGlean-<package.json版本>-windows-amd64-portable.zip`）。
- **Robolectric 路径可配置**：`android/app/build.gradle.kts` 支持 `-ProbolectricDir` > 环境变量 `ROBOLECTRIC_DIR` > 原默认路径（不改变 Windows 运行时行为）。

### 验证口径

- 侧车：`npm test` 33/33、`test:e2e` 11/11、`test:spaces` 2/2、`test:collect`（真实本地视觉模型）通过。
- FrameGlean：`npm test`（含 `pretest` 镜像守卫 + 26 个单测/契约/实时侧车测试）全绿；开发版宿主采集回填、扫码登录、AI 工作台、错误横幅、人机接管/并行/提示音 E2E 全部通过。
- 发布物：Windows `setup.exe`（NSIS）与 `portable.zip` 输出为 `2.2.1` 新文件名，配套 `FrameGlean-2.2.1-SHA256SUMS`。本版未自动推送 GitHub、未替换任何已发布 Release 资产。

## 2026-12-27 — Agent 优先重构：ego(lite) 窗口切换、人机并行接管与 BitComet 风格完成提示音

### 新增

- **面向经常使用 Agent 的用户重排首页与侧栏**：
  - 左侧分组「AI」改为「Agent」，首项改名「AI 工作台」（`ai-browser`）；默认启动首页即为 AI 工作台（`config.json` 的 `agent.startOnAi` 可关；`--tool` / `--url` / `--autorun` / 显式载入媒体文件优先，不被默认首页覆盖，载入媒体时自动切到媒体信息页）。
  - 右上角原「设置」按钮改为 **`ego(lite)` 窗口/空间切换器**（`#egoSwitchBtn`，带运行中任务数角标）：任何页面点击弹出非模态切换面板（`renderer/agent-hub.js`），显示「FrameGlean 工具台」（一键回你刚才用的工具）、「＋ 我的窗口」（自己浏览网页的人工空间）与各 AI 空间的实时缩略图、归属徽章（AI 干活中 / 你已接管 / 待人工 / 我的窗口）和目标，支持直接进入窗口、接管、交还 AI、关闭窗口；底部可直达 AI 工作台总览与提示音设置。
  - 左下角侧栏「设置」字体由 12px 放大到 **15px 加粗**（图标 20px），统一设置仍从左侧栏底部打开。
- **窗口现场视图（AI 工作台第 4 视图 `space`，`renderer/ai-space.js`）**：
  - 顶部窗口标签条（AI 空间与我的窗口并列）随时切换窗口、关闭窗口、新建窗口/任务；浏览器栏支持后退/前进/刷新、地址栏回车跳转、多页签切换（`activate`）。
  - **我接管（暂停 AI）→ 直接人工操作 → 交还 AI 继续干**闭环：侧车 `RunManager.takeOverSpace` 给正在运行的会话置 `userPaused`（中断正在进行的模型请求不重试），在当前工具动作结束后进入 `waiting_user`；对未执行的同批剩余工具调用自动补齐 `role=tool` 消息（`_fillSkippedTools`，同时修复 `handoff`/`finish` 多工具调用时跳过剩余调用可能导致的孤立 `tool_calls` 接口报错）。人在截图上单击/双击/滚轮，点画面后直接敲英文/回车/方向键，中文通过下方输入条 `keyboard.insertText` 输入（支持输入法文本）；交还调 `manager.releaseSpace` → 原空间 `resume` 续跑并带上人工备注。
  - 「我的窗口」：通过侧车 `POST /api/spaces` 创建的纯人工浏览器空间（`ownership='user'`，不绑定 AI 任务），人可自由浏览，同时其他空间里的 AI 照常后台工作。
  - **完成后保留结果窗口**：FrameGlean 新建任务默认传 `keep_open: true`——任务完成后只保留当前结果页（关闭中间过程页省内存）并把窗口归属转为 `'user'` 供人继续操作（侧车 `keep_open` 默认仍为 `false`，保持原 API/测试契约不变；`tools.mjs` 的 `finish` 分支与 `manager.mjs` 的 `_closeSpace` 同步支持）。
- **人机并行与全局后台监控（`renderer/agent-hub.js`，不随工具页切换销毁）**：
  - 离开 AI 工作台后任务照常后台跑；切到非 AI 工具页且后台有未结束任务时，右下角浮出「AI 后台干活中」胶囊（点击展开任务进度列表、点任务直达现场、一键开关完成提示音）。
  - 完成时弹出右上角非模态完成卡片（8 秒自动消失，点「查看」直达任务现场）；可选发 Windows 系统通知（HTML5 `Notification` 指定 `silent: true`，**不让系统通知再响一遍系统声**）。
  - 后台轮询走新增轻量 `emerge:aiMonitor` IPC：侧车未运行时不拉起侧车只做健康探测，不增加纯视频工具使用开销。
- **完成提示音（BitComet 下载完成提示风格，后台 AI 全程静音）**：
  - **AI 浏览器与采集浏览器都加 `--mute-audio`**（侧车 `chromium.mjs` / `collector.mjs`），网页自动播放视频也不会在后台发出声音；任务执行过程不播放任何声音，只在完成时响一次（失败默认不响，可单独开启）。
  - **4 种原创合成音效**（`build/make-sounds.py` 用 Python 正弦/泛音与指数衰减包络合成 44.1kHz WAV，无版权依赖）：`chime.wav`（默认「BitComet 经典双音」，C6→G6 纯五度上扬金属铃）、`bell.wav`（「水晶单铃」，单声余韵）、`marimba.wav`（「柔和木琴」双音）、`arcade.wav`（「轻快三音」琶音），位于 `assets/sounds/`（随 asar 打包）。
  - 播放采用 Web Audio API（`AudioContext.decodeAudioData` + `GainNode` 精确音量控制，解码失败自动回退双音振荡器合成）；主进程 `webPreferences` 显式设 `autoplayPolicy: 'no-user-gesture-required'`，保证后台无人点击时也能正常响铃。
  - **严格「只响一声」**：每个 run 完成状态在发声音前先写入 `notified` 集合（内存 + `localStorage` 最近 200 条防重启重响），首次拉取快照把历史终态全部记为已通知（不补响老任务），异步解码并发拉取也只触发一次播放；试听单独计数互不污染。
- **统一设置新增第 7 个页签「Agent 与提示音」（`settings.js` `agent`）**：提示音开关、4 音效卡片选择即试听 + 单独试听按钮、音量滑条（松手试听）、仅后台时响、失败也响、Windows 通知、并行任务数 1–6（默认 3，写 `MAX_CONCURRENT_RUNS`）、启动默认进入 AI 工作台开关。对应 `config.json` 的 `agent` 段（主进程 `normAgent` 校验并随 `config:get` / `config:set` 返回）。
- **新增侧车空间 HTTP 接口与桥接**：侧车 `app.mjs` 增加 `POST /api/spaces`（人工空间）、`GET|DELETE /api/spaces/:id`、`GET /api/spaces/:id/screenshot`（JPEG 实时截图，`Cache-Control: no-store`，CORS 放行 DELETE）、`POST .../input`（AI 运行时未接管返回 409 防抢鼠标；支持 click/dblclick/wheel/type/press/goto/back/forward/reload）、`POST .../takeover`、`POST .../handback`、`POST .../activate`；`GET /api/spaces` 每项附加当前活动页 `url`/`title` 与最近关联任务 `runId`/`runStatus`/`goal`。FrameGlean `emerge.js` / `main.js` / `preload.js` 补齐对应 `emergeAiSpace*` 桥接方法。

### 加固

- `EmergeBridge.ensure()`：已有侧车子进程仍存活但健康检查暂时超时时，延长等待（最长 15s 重试）而不另起第二个侧车进程；确认持续无响应才先清理旧进程再重启，避免高负载下重复拉起导致空间「丢失」到另一实例。
- 侧车 `emerge.js` 侧车桥启动时同步把 `agent.maxConcurrent` 注入 `MAX_CONCURRENT_RUNS`；`config:set` 只在 `vision` 或 `agent.maxConcurrent` 变化时触发 `restartIfIdle()`，改音量/提示音开关等纯前端设置不重启后台浏览器。

### 验证

- 侧车：`npm test` 20/20、`npm run test:e2e` 11/11、`npm run verify` 10/10 保持通过；新增 `test/spaces-e2e.mjs`（`npm run test:spaces`）验证我的窗口输入转发与严格 `tool_calls` 配对的接管/交还续跑（2/2 通过）。
- FrameGlean 端到端：新增 `test/frameglean-agent-e2e.mjs`（`npm run test:agent-e2e`，真实 Chrome + 本地假 OpenAI 服务严格校验工具配对），验证默认 AI 工作台、顶部 `ego(lite)` 按钮、左下设置 15px 字号、音效试听/持久化、英文零中文残留、布局几何断言（输入框不被挤宽、键盘条不被任务坞遮挡）、2 个后台任务并行时人在其他页操作不被抢界面 + 完成**恰好响 2 声且多等 2.2s 不重复响**、点卡片「查看」直达现场、`ego(lite)` 面板进窗口→接管→截图坐标点击 + 中文输入（页面 title 实测变为 `B:1:人输入的中文`）→交还续跑成功且原空间不变且只多响 1 声、结果窗口保留归属人。开发版、安装版（`FG_PACKAGED=1`）、绿色版（`FG_EXE`）全部通过；原有 `test:frameglean-ai`、`test:frameglean-ai-err`、`test:frameglean`（爆款库采集）与 CLI `--tool`/`--shot` 也全部回归通过。

## 2026-12-27 — AI 浏览（参考 ego lite 形态）与统一设置 · 标题栏 ffmpeg 信息移入设置

### 新增

- **AI 浏览（左侧栏「AI → AI 浏览」，`renderer/ai.js`）**：把内置涌现浏览器侧车的自主 Agent 能力做成 FrameGlean 原生界面（暗色铜色美学，形态参考 ego lite 的 Spaces + 任务现场）：
  - **Spaces 总览**：空间卡片（实时状态徽章、最新截图/占位画面、引擎与策略标签、运行中任务的快捷取消）、「+ 新建任务」卡片、最近任务列表；未连接侧车时给「重试连接 / 打开设置」入口。
  - **新建任务**：目标（必填）、起始 URL（可选）、执行方式（AI 模型 / 离线演示策略，未配置模型时默认演示策略）、最大步骤（1–60，默认 24）。
  - **任务现场**：顶部常驻当前目标与状态徽章（排队中/运行中/等待人工/已完成/失败/已取消）+ 取消 / 再跑一次 / 返回总览；左侧实时画面（浏览器框 + 地址栏 URL + 最新截图）与指标（步数、工具调用、模型调用、Token、耗时、事件数、截图状态）；右侧分步骤卡片（思考/说明、工具名、参数、状态、耗时、可展开返回、红色错误块）+ 可折叠原始事件 JSON。
  - **错误与人工接管**：失败时顶部红色错误横幅展示具体原因（模型接口连接失败、HTTP 状态码、工具连续失败熔断等），对应步骤调用同步标红；`handoff` 进入 `waiting_user` 时展示说明输入框与「我已完成，继续执行」在原空间续跑。
  - **轮询与状态保护**：自适应轮询（Spaces 空闲 1.8s / 有活动任务 0.9s；任务现场运行中 0.6s、排队 0.65s、等待人工 1.3s、终态 3s），丢弃过期响应，签名去重避免输入框重建丢焦点；切换到其他工具再切回保留现场；新增 `i18n.js` 英文词条与动态正则，英文界面无中文残留。
- **统一设置（`renderer/settings.js`）**：标题栏右上角与侧栏底部各有一个「设置」入口，集中所有已有可修改项，分 6 个页签：
  - `通用`：界面语言、自动检查更新、默认保存位置（`videoDir` 下载视频目录 / `subDir` 字幕目录：更改 / 打开 / 恢复默认，复用 `path:getDirs` / `path:pickDir` / `shell:open` / `config:set`）、关于与免责声明入口；
  - `AI 模型`：`ai.baseUrl` / `model` / `apiKey` / `preset`（智谱 GLM-4.7-Flash、DeepSeek、硅基流动、Ollama 本地预设，Key 留空保留旧值，掩码提示，显示/隐藏切换，保存与测试连通）；与爆款库「一键拆解」共用配置；
  - `链接解析`：`customEndpoint` 自定义解析服务地址；
  - `下载与预览`：`download.maxThreads`（1–32）/ `startThreads` / `chunkKB` / `autoExpand` 与 `preview.channel`（与链接页设置面板共用同一份配置）；
  - `内置浏览器与视觉`：`vision`（baseUrl、model、llama-server 路径、模型 .gguf、mmproj、端口、GPU 层数、上下文长度、超时、autostart），带视觉模型状态检测；
  - `环境与路径`：ffmpeg / ffprobe / yt-dlp 路径与状态（一键复制）、ffmpeg 版本、应用版本、userData 目录、更新 yt-dlp、内容工作台目录（`workbenchDir` 更换位置 / 打开文件夹）。

### 调整

- **标题栏与侧栏底部不再显示 ffmpeg 信息**：`renderer/index.html` 移除 `#ffVersion` / `#envInfo` 展示与 `app.js` 对应写入；标题栏右侧只保留应用名/版本与「设置」按钮。ffmpeg 路径与版本移入「设置 → 环境与路径」。`app:info` 的 `version` 字段保留供环境页展示。
- **AI 配置与视觉配置热生效**：`main.js` 新增 `normVision` 并在 `config:get` / `config:set` 中返回规范化 `vision`；`ai:config` 支持 patch 合并并返回 `preset`；AI 或 `vision` 配置保存后调用 `EmergeBridge.restartIfIdle()`（无排队/运行中任务时重启侧车加载新配置）。
- **侧车桥 `emerge.js` 扩展**：新增 `_request` 通用请求（超时与 JSON 错误解析）、`_abs` 截图 URL 绝对化、`aiStatus/aiRuns/aiRun/aiCreate/aiCancel/aiResume/aiSpaces/restartIfIdle`；侧车启动时注入 `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY` / `LLM_PROVIDER`（读取 `config.json` 的 `ai`，与 AI 拆解共用），`vision` 映射为 `VISION_*` 环境变量；新增对应 IPC `emerge:aiStatus|aiRuns|aiRun|aiCreate|aiCancel|aiResume|aiSpaces` 与 preload 绑定。

### 验证

- 侧车单测 `npm test` 20/20 通过；新增可复跑 UI 自动化 `test/frameglean-ai-ui.mjs`（`npm run test:frameglean-ai`）与 `test/frameglean-ai-err.mjs`（`npm run test:frameglean-ai-err`），支持开发版与 `FG_PACKAGED=1` 打包版。
- 安装版（`%LOCALAPPDATA%\Programs\FrameGlean`）与绿色版（`E:\视频提取\FrameGlean`）打包态冒烟：标题栏无 ffmpeg、6 个设置页签切换正常、保存目录回显与恢复默认落盘正确、通用页英文零中文残留（语言按钮「中文」除外）、下载设置保存（`maxThreads=12/startThreads=4/chunkKB=512`）；离线演示任务约 1.4s 完成，结果含「星海 Pro 无线耳机 / ¥299」，6 步 6 次工具调用、截图正常；不可达模型（`127.0.0.1:9`）任务进入「失败」并显示错误横幅与失败调用；全程 0 `pageerror`。

## 2026-12-27 — 预览通道重构（本地合流 / 双流从属同步 / 下载线程 1–32 可调）

### 新增

- **预览通道 A「本地合流」**：yt-dlp 解析额外给出预览专用流（720p H.264 + AAC，`preview` 字段）；渲染层用 MediaSource 的视频/音频两个 SourceBuffer 挂到**同一个 `<video>`**（单时钟，天然音画同步），不启 ffmpeg。拖动到未缓冲区间自动切到通道 C 从目标时间继续。
- **预览通道 C「双流从属同步」**：video 为主、audio 为从；video `waiting/stalled` 立即暂停音频；rAF 漂移控制（>750ms 直接定位、>60ms 以 ±8% 速率平滑追帧）；两侧缓冲就绪才开播。爆款详情内嵌播放器同步升级，并使用 720p 预览流。
- **预览通道 B「直连代理」**：单文件直链保持原样；HLS 仍走本地转封装；爆款库/抖音等无 `preview` 的分离流继续走通道 C。
- **「下载与预览设置」面板**（链接提取页）：最大下载线程 1–32（默认 16）、起始线程（默认 6）、分片大小（自动 / 256KB / 512KB / 1MB / 2MB / 4MB / 8MB）、慢速自动扩容开关、预览通道（自动 / 本地合流 / 双流同步 / 直连代理）。写入 `config.json` 的 `download` / `preview`，即时生效；metaBar 显示当前通道与已缓冲秒数。

### 修复 / 调整

- `downloader.fetchToFile`：线程与上限夹取 1..32；手动分片 ≥64KB 真正生效，自动分片按上限反推 4 块/线程；自动扩容可关闭；启动日志打印起始/上限/分片/自动扩容。
- `stream://` 代理改回 Node `fetch`（undici）：Chromium `net.fetch` 与 yt-dlp 对 googlevideo 出口（IPv4/IPv6）选择常不一致导致 403/416；主进程启动清理宿主代理环境变量以保持同一出口。
- CSP `connect-src` 放行 `stream:`、stream scheme 开启 `corsEnabled`，渲染层可 `fetch(stream://)` 读流喂 MSE。

### 验证

- 真实 YouTube 自动模式走本地合流（720p `avc1.4D401F` + `mp4a.40.2`）：解析约 7s、缓冲后起播，单流同步、已缓冲 7s；拖到 300s 自动切双流从属同步并从 300s 继续（视频/音频均 t≈300.01s）。
- 强制双流：起播后漂移 -0.38 → -0.26 → -0.16 → -0.09s 收敛。
- 下载线程：本地 Range 服务验证分片 256KB/512KB 与起始线程、上限日志一致；非法值 99 被夹取为 32。

## 2026-12-27 — 修复：YouTube 等远程预览卡在 0:00

### 修复

- **网络出口不一致导致预览卡死**：从 IDE / 沙箱 / 终端类宿主启动时，进程会继承 `HTTP(S)_PROXY` 环境变量；`yt-dlp` 子进程走 env 代理拿到「锁定代理出口 IP」的直链（googlevideo URL 带 `ip=` 参数），而主进程 `fetch` 不走 env 代理直接访问 → 上游返回 HTTP 416/403，`<video>` 一直停在 0:00 且无报错。现在启动时清理宿主注入的代理环境变量，主进程 `stream://` 代理改用 Electron `net.fetch`（与 Chromium 共用系统代理出口），子进程与播放走同一出口。
- **预览失败不再无声卡住**：`<video>` / 音频轨 `error` 事件会写入状态栏与标签（「预览加载失败：…可直接点下载视频」）；`stream://` 上游非 2xx 时主进程记录 `[stream] HTTP <status>` 日志。
- 去掉 `main.js` 中重复的 `FRAMEGLEAN_USER_DATA` 隔离块。

### 验证

- 带 `HTTPS_PROXY` 启动安装版（打包后的 2.2.0）实测 YouTube 链接：5s 解析成功，约 3s 出画面（时长 791.7s），6s 时音视频同步推进，页面零报错；绿色版 / 全新启动同样通过。

## 2026-12-27 — 维护更新（版本号仍 v2.2.0，重打包）· 快捷方式名去掉“拾帧”

### 调整

- 桌面快捷方式与开始菜单快捷方式的文件名改为 `FrameGlean.lnk`（原 `拾帧 FrameGlean.lnk`）；安装程序 `_pkg/installer.nsi` 新增 `SHORTCUT_NAME "FrameGlean"`，安装时自动清理旧版带“拾帧”的快捷方式，卸载时两者一并删除。
- 其他保持原样：应用名/安装包名/卸载项仍为「拾帧 FrameGlean」，开始菜单文件夹仍为 `拾帧 FrameGlean`，应用图标与启动参数不变。


## 2026-12-27 — 登录弹窗自动关闭 + 真实抖音页取数校准

### 改进

- **登录弹窗自动关闭**：内置采集遇到登录弹窗时不再一律停在「等待扫码登录」，而是自动点击弹窗右上角 ×（找不到时用 `Esc` 兜底）继续读取；只有关闭无效或页面仍强制登录/验证码时才进入扫码等待。抖音无登录态实测可完整取数。
- **抖音字段抽取校准**：互动数按页面底部「赞/评/藏/转」四连数字解析，排除账号资料的粉丝/获赞数字；作者多候选打分（右侧作者块优先、排除评论区与“我的/首页/推荐”）；文案剥掉尾部计数/举报/发布时间。
- **视觉模型提示**：互动数原样抄写页面字符串（如 `7.9万`、`8079`），由本地解析换算，避免大数换算错位。


## 2026-12-27 — 内置浏览器采集集成（本机构建验证）

### 新增

- **内置浏览器采集（涌现浏览器侧车）**：「链接提取 → 存入爆款库」改为全程无窗口采集——持久化 Chrome Profile 打开原文链接 → 截图 → 本地视觉模型（Qwen3.5-4B Q4_K_M + llama.cpp CUDA）识别 → 自动回填爆款库；只补空/零值，不覆盖手填数据。首次登录在内嵌面板展示二维码，扫码后自动继续并复用登录态；失败可重试或回退旧刷新方式。
- **爆款库详情页**新增「内置浏览器采数据」按钮；截图留证到 `%APPDATA%\FrameGlean\emerge-shots`。
- 打包：`_pkg/sync-emerge.js` 同步侧车；`_pkg/pack.js` 将 `emerge-browser/` 作为 `extraResource` 打入 `resources/`（不进 asar）。
- 测试/多开隔离：环境变量 `FRAMEGLEAN_USER_DATA` 可覆盖 userData。

### 修复

- **bitbrowser 私有协议弹窗**：在全局 `web-contents-created` 与隐藏解析窗口补充 `will-frame-navigate` / `will-redirect` 拦截，子框架与 302 跳转到 `bitbrowser://` 等非 http(s) 协议不再交给 Windows，消除「获取打开此 'bitbrowser' 链接的应用」弹窗。
- CSP `img-src` 放行 `http://127.0.0.1:*`（本机侧车截图），修复面板截图被 CSP 拦截。

### 说明

- 「浏览器打开」仍使用系统默认浏览器（保留）；「刷新数据」仍保留作为回退。
- 本地视觉模型与推理程序路径由 `resources/emerge-browser/.env` 的 `VISION_*` 配置（本机：`E:\LocalAI\...` 与 `E:\涌现\工具\llama.cpp\cuda\`）。


## v2.3.0 — 2026-12-26（Android 首发 · 预发布）

### 新增

- **Android 全功能版**（`android/`，Kotlin + Jetpack Compose，包名 `com.luofu125.frameglean`，minSdk 26 / targetSdk 35，arm64-v8a）：24 个工具全部覆盖——内容工作台 4 页（爆款库 / 素材管理 / 对标账号 / 数据复盘）、链接提取（内置规则 + WebView 截流 + OkHttp 多线程 Range 下载）、17 个视频/分析工具（媒体信息、MD5、提取音频/帧/封面、压缩、格式转换、GIF、裁剪、旋转镜像、去水印、添加文字、画中画、剪辑、变速、配乐混音）、在线模型、关于。
- 文案提取：whisper.cpp JNI（`libframeglean_asr.so`）+ 内置 `ggml-base-q5_1.bin`，其余模型应用内下载。
- 中英文界面（`values/strings.xml` + `values-zh-rCN/strings.xml`），关于页可切换语言。
- 30 个单元测试（MediaPlan / Workbench / Misc + Robolectric Compose 冒烟）。
- Release 签名配置（`release.keystore` 与 `keystore.properties` 不入库）。

### 说明

- 本版先以 **预发布（pre-release）** 形式发布，只含 Android APK；真机验收通过后再转正或并入下一版。
- Windows 资产沿用 v2.2.0，无改动。

## v2.2.0 — 2026-12-26

### 新增

- 中英文界面切换：关于页新增「语言 / Language」（简体中文 / English），即时生效并记住选择（`config.json` 的 `language`）。
- 关于页显示语言行；侧栏、工具页、表单、对话框、免责声明等全部界面文案支持英文。

### 变更

- 项目更名为 **拾帧 FrameGlean**（原名 视频提取 Studio）：可执行文件 `FrameGlean.exe`、安装目录 `%LOCALAPPDATA%\Programs\FrameGlean`、用户数据目录 `%APPDATA%\FrameGlean`（首次启动自动迁移旧 `config.json`）、AppUserModelID `com.luofu125.frameglean`、发布资产前缀 `FrameGlean-`。
- GitHub 仓库更名为 `luofu125/frameglean`（旧地址自动重定向）。

## v2.1.2 — 2026-12-22

### 修复

- 链接提取页「解析服务设置」展开后内容被裁、无法输入/保存：`.form` 是 flex 列容器且 `.svcbox` 带 `overflow:hidden`，展开后被压缩（`scrollHeight` 不涨、滚不动）。给 `.form` 直接子项加 `flex-shrink:0`，并在展开时把面板滚进视口。

## v2.1.1 — 2026-12-22

### 修复

- 抖音解析顺序调整：先页面截流，yt-dlp 挪到兜底；直链不再加载页面。
- 内容工作台「一键拆解」前保存参数补 `payload` 包裹。
- 拖拽载入改用 `webUtils.getPathForFile`（Electron 32+ 已移除 `File.path`）。
- whisper.cpp 始终传 `-l`（自动识别显式传 `auto`），修复识别/翻译按英文解码的问题。
- 刷新进度序号多 +1 的问题。
- 工作台写入串行队列 + 长任务按 id 合并，避免整份 state 覆盖；Markdown 镜像只删自己写过的文件、文件名加 id 前缀、旧命名自动迁移。

### 优化

- 解析结果缓存（签名类 5 分钟 / 稳定类 6 小时，≤200 条）、probe 缓存（LRU 100）、ASR 转录/翻译缓存（≤200MB LRU）、预览转封装缓存（2GB LRU）。
- 临时目录启动清 24 小时前残留、退出全清；Chromium 磁盘缓存封顶（50MB / 20MB）。
- 下载器扩容阈值 6MB/s → 1.5MB/s、最多 24 线程、256KB 块；`app:info` 异步 + 缓存；whisper 线程用 `os.availableParallelism`。
- 打包体积：默认只随包 `ggml-base-q5_1.bin`（small 及以上首次使用时在线下载）；Chromium locales 裁到 4 个；安装包改 LZMA solid。成品 722MB → 551MB，安装包 406MB → 216MB。
- 删除过期的 `_pkg/app.js`。

## v2.1.0 — 2026-12-22

### 新增

- 应用内更新（仿 FlClash）：关于页新增「检查更新」按钮与「自动检查更新」开关；启动时自动检查一次，发现新版本后一键下载（多线程 Range）、SHA-256 校验，再静默安装并重启。
- 仅安装版支持自动更新；便携版提示前往发布页下载。
- 关于页新增完整免责声明与 GPL-3.0 许可标识，仓库新增 LICENSE 与免责声明段落。

### 其他

- 窗口 AppUserModelID 改为 `com.luofu125.videoextract`。

## v2.0.0 — 2026-12-22

首个公开版本。

### 新增

- 界面改为 FlClash / prism_ui 设计语言：Material You 暗色色板（铜色 `#CE8B59` 种子经 HCT 生成）、表面 4 级层级、超椭圆圆角、M3 曲线与弹簧动效。
- 提供 Windows x64 安装包（`setup.exe`）与免安装版（`portable.zip`）。
- 版本号统一为 2.0.0。

### 功能

- 17 个视频工具：媒体信息、MD5 校验、提取音频 / 帧 / 封面、压缩、格式转换、GIF、裁剪、旋转镜像、去水印、添加文字、画中画、剪辑、变速、配乐混音。
- 链接提取：B 站 / 抖音等平台解析，页面内预览，多线程分段下载。
- 文案提取：内置 whisper.cpp 离线识别，双语对照，模型在线下载。
- 内容工作台：爆款库、素材管理看板、对标账号、数据复盘。
