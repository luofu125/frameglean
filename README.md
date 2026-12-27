<div align="center">

<img src="assets/icon.png" alt="拾帧 FrameGlean" width="88">

# 拾帧 FrameGlean

面向 Windows 与 Android 的本地视频处理工具：链接提取、文案提取、常用转码剪辑与内容运营工作台。（原名 视频提取 Studio）

[![Release](https://img.shields.io/github/v/release/luofu125/frameglean?style=flat-square&label=release)](https://github.com/luofu125/frameglean/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/luofu125/frameglean/total?style=flat-square&logo=github)](https://github.com/luofu125/frameglean/releases)
[![Platform](https://img.shields.io/badge/platform-Windows%2010%20%2F%2011%20x64%20%C2%B7%20Android%208.0%2B%20arm64-0078D4?style=flat-square)](#下载)
[![License](https://img.shields.io/github/license/luofu125/frameglean?style=flat-square)](LICENSE)

[下载](#下载) · [功能](#功能) · [使用](#使用) · [从源码构建](#从源码构建) · [更新日志](CHANGELOG.md)

</div>

<p align="center">
  <img alt="拾帧 FrameGlean 界面" src="snapshots/preview.png" width="92%">
</p>

## 功能

- **17 个视频工具**：媒体信息、MD5 校验、提取音频 / 帧 / 封面、压缩、格式转换、GIF、裁剪、旋转镜像、去水印、添加文字、画中画、剪辑、变速、配乐混音。
- **Agent 优先工作台（Windows，2026-12-27）**：默认首页即「AI 工作台」（左侧栏「Agent」分组），形态参考 [ego lite](https://github.com/citrolabs/ego-lite) 的人机并行 Spaces：你正常用爆款库、链接提取、转码等工具（或在自己的浏览器窗口里浏览），AI 在各自独立 Space 里后台并行干活，**不抢鼠标、不切你页面、全程无声**。右上角 **`ego(lite)`** 按钮是窗口/空间切换器，随时切换「我的窗口」与各 AI 空间；进入窗口视图还能直接**接管画面**（AI 安全暂停，你在截图上直接点击/输入）再**交还 AI** 原空间续跑。
- **完成提示音（BitComet 下载完成风格）**：后台 AI 干活全程静音（浏览器强制 `--mute-audio`），**完成时只响一声**（4 种原创合成音效：BitComet 经典双音 / 水晶单铃 / 柔和木琴 / 轻快三音），弹非模态完成卡片可一键查看结果；设置里可选声音、点选试听、调音量、开关与 Windows 通知。
- **统一设置（Windows）**：左侧栏底部大号「设置」集中所有可修改项（7 个页签：通用、Agent 与提示音、AI 模型、链接解析、下载与预览、内置浏览器与视觉、环境与路径）。ffmpeg 路径与版本信息从标题栏隐藏并移入「环境与路径」。
- **链接提取**：粘贴分享文案自动识别链接，支持 B 站、抖音等平台；解析后可在窗口内直接预览，下载走多线程分段。
- **文案提取**：内置 whisper.cpp 离线语音识别，输出带时间轴的字幕，支持双语对照与模型在线下载。
- **内容工作台**：爆款库、素材管理看板、对标账号、数据复盘；数据落在本地 `state.json` 与 Markdown 镜像。
- **内置浏览器采集（Windows，2026-12-27 维护更新）**：「存入爆款库」自动调起本机无头 Chrome/Edge 侧车（涌现浏览器）打开作品页 → 截图 → 页面 DOM + 本地视觉模型识别 → 回填标题/作者/点赞/评论/收藏/转发/文案；遇登录弹窗先自动点右上角 × 关闭继续读取，关不掉才在面板里扫码（仅首次）；只补空/零值，不覆盖手填数据。「浏览器打开」「刷新数据」保留原样。
- **内置浏览器容错与路径设置（Windows，v2.2.2）**：侧车懒启动浏览器，没装 Chrome/Edge 或路径异常时仅当前操作返回可读中文错误，不再拖垮采集与 AI 接口；「设置 → 内置浏览器与视觉」可点「浏览…」手动指定 chrome.exe / msedge.exe。
- **应用内更新**：关于页可检查更新；安装版自动下载、校验并静默升级，便携版跳转发布页。
- **中英文界面**：关于页可切换 简体中文 / English，即时生效。
- **Android 手机版功能（v2.4.0）**：沿用首页 4 页签 + 抽屉交互，补齐 OpenAI 兼容 AI 设置与爆款库五段 AI 拆解、抖音 / 哔哩哔哩 / 直链解析加固与自定义解析服务、下载线程 1–32 设置与三通道预览（单流直连 / 双流从属同步）、字幕 AI 翻译与桌面同源导出格式、应用内下载并安装 APK（SHA-256 校验）；并新增**轻量 AI 工作台**（本机 WebView + OpenAI 兼容模型 + 实时接管与中文输入）与 **Horizon 资讯雷达**（RSS / Google News / Hacker News / GitHub Trending → AI 评分 → 本地 Markdown 简报）。
- **全部本地完成**：ffmpeg、ffprobe、yt-dlp、whisper.cpp 全部内置，不依赖外部运行环境，不联网也能用。
- **FlClash / prism_ui 设计语言**：Material You 暗色色板（铜色 `#CE8B59` 种子经 HCT 生成）、表面 4 级层级、超椭圆圆角、M3 曲线与弹簧动效。

## 下载

从 [GitHub Releases](https://github.com/luofu125/frameglean/releases) 获取最新版本。

| 平台 | 最新发布与下载 | 说明 |
| --- | --- | --- |
| Windows 10 / 11 x64 | **v2.2.2（正式版 Latest）**：[安装包 setup.exe](https://github.com/luofu125/frameglean/releases/download/v2.2.2/FrameGlean-2.2.2-windows-amd64-setup.exe) · [免安装 portable.zip](https://github.com/luofu125/frameglean/releases/download/v2.2.2/FrameGlean-2.2.2-windows-amd64-portable.zip) · [SHA256SUMS](https://github.com/luofu125/frameglean/releases/download/v2.2.2/FrameGlean-2.2.2-SHA256SUMS) | 安装版按用户安装到 `%LOCALAPPDATA%\Programs\FrameGlean`，带桌面与开始菜单快捷方式；免安装版解压即用，删目录即卸载。支持应用内自更新到 v2.2.2。 |
| Android 8.0+（arm64） | **v2.4.0（预发布 Pre-release）**：[下载 APK](https://github.com/luofu125/frameglean/releases/download/v2.4.0/FrameGlean-2.4.0-android-arm64.apk) · [SHA256SUMS](https://github.com/luofu125/frameglean/releases/download/v2.4.0/FrameGlean-2.4.0-SHA256SUMS) · [发布说明](https://github.com/luofu125/frameglean/releases/tag/v2.4.0) | 补齐 OpenAI 兼容 AI 与拆解、Horizon 资讯雷达、轻量 AI 工作台、三通道预览与线程设置、应用内更新。签名证书与 v2.3.0 / v2.4.0 相同，已装旧版可直接覆盖安装。保持预发布是因为桌面当前版本为 v2.2.2，避免 `releases/latest` 指向无 Windows 安装包的版本。 |

**首次运行（Windows）**：程序未做数字签名，Windows SmartScreen 提示时点「更多信息」→「仍要运行」。

**Android 安装**：把 APK 传到手机（数据线 / 微信文件传输助手等）→ 点击安装 → 允许「安装未知应用」→ 打开「拾帧 FrameGlean」。

**卸载**：安装版在系统「应用和功能」里卸载；免安装版直接删除文件夹。配置保存在 `%APPDATA%\FrameGlean\config.json`（从旧版升级会自动迁移），工作台数据默认在 `文档\内容工作台\`。

## 使用

**链接提取**：把分享链接或整段分享文案粘进输入框，点「解析链接」。解析成功后可直接在预览区播放，点「下载视频」落盘。

**文案提取**：选择「文案提取」，粘链接或载入本地文件，点「解析文案」；结果可复制字幕、生成双语对照或下载字幕文件。

**内容工作台**：左侧「内容」分组有爆款库、素材管理、对标账号、数据复盘四个页签；AI 拆解走「复制提示词 → 粘贴结果」，不强制配置 API Key。

**内置浏览器采集**：链接提取页点「存入爆款库」会自动弹出采集面板（全程无窗口），爆款库详情页也可点「内置浏览器采数据」单条重跑。登录弹窗默认先自动点 × 关闭继续读；关不掉或页面仍强制登录/验证码时，面板会放大显示二维码供扫码，登录态保存在本机 `%APPDATA%\FrameGlean\emerge-profile`。采集依赖本机 Node 侧车与系统 Chrome/Edge；若未找到浏览器或浏览器装在非标准目录，可在「设置 → 内置浏览器与视觉」用「浏览…」指定 chrome.exe / msedge.exe。本地视觉模型不随包分发，未配置时退回页面 DOM 抽取。

**下载与预览**：链接提取页的「下载与预览设置」或「设置 → 下载与预览」可调 **最大下载线程数（1–32）**、起始线程、分片大小（自动 / 256KB–8MB）、慢速自动扩容与预览通道。预览默认「自动」：分离的音视频优先用**本地合流**（浏览器 MSE 把两条流转进同一个 `<video>`，音画天然同步，不启 ffmpeg）；拖到未缓冲区间自动切到**双流从属同步**（音频严格跟随视频）；单文件/HLS 走直连代理或本地转封装。

**统一设置**：左侧栏底部点「设置」（右上角已改为 `ego(lite)` 窗口切换器）：
- **通用**：语言、自动检查更新、视频/字幕默认保存目录（更改/打开/恢复默认）、关于与免责声明。
- **Agent 与提示音**：完成后响一声开关、4 种音效选择/试听、音量、仅后台响、失败也响、Windows 通知、并行任务数 1–6、启动默认进 AI 工作台。
- **AI 模型**：AI 任务与爆款库「一键拆解」共用的 OpenAI 兼容接口（预设：智谱 GLM-4.7-Flash、DeepSeek、硅基流动、Ollama 本地）；Key 留空表示不改，支持测试连通。
- **链接解析**：自定义解析服务兜底地址。
- **下载与预览**：下载线程 1–32、分片、自动扩容、预览通道。
- **内置浏览器与视觉**：浏览器程序路径（留空自动寻找系统 Chrome / Edge，可点「浏览…」指定 chrome.exe / msedge.exe）、本地视觉模型接口、`llama-server` 与 `.gguf` / `mmproj` 路径、GPU 层数、上下文长度、自动拉起等；保存后内置浏览器侧车空闲自动重启生效。
- **环境与路径**：ffmpeg / ffprobe / yt-dlp 路径与状态、ffmpeg 版本、更新 yt-dlp、内容工作台目录。

**AI 工作台与 ego(lite) 窗口**：默认首页就是「AI 工作台」→「新建任务」填目标（可选起始链接、最大步骤；默认勾选完成后保留结果窗口供你接手）→ 选「AI 模型」或「离线演示策略」→ 开始执行后你可以立刻切回其他工具干活，AI 在后台跑。右上角 `ego(lite)` 随时弹出窗口/空间切换面板；在「窗口视图」里点「我接管」AI 会暂停当前步骤不抢鼠标，你在截图上直接点击、滚轮、输入中文（下方输入框回车发送），再点「交还 AI 继续干」即可。任务页顶部是常驻目标与状态，左侧是实时截图与指标，右侧是分步骤工具调用详情与错误横幅。运行数据保存在 `%APPDATA%\FrameGlean\emerge-data\`。

更完整的说明见应用目录内的 `使用说明.txt`，开发与实现细节见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 从源码构建

需要 [Node.js](https://nodejs.org/) 20+ 与 Windows 10 / 11 x64。

```bash
git clone https://github.com/luofu125/frameglean.git
cd frameglean
npm install
npm start
```

测试与镜像守卫：

```bash
npm run verify:emerge   # 校验 emerge-browser/ 镜像与侧车源仓 SHA-256 一致、无陈旧多余文件
npm test                # pretest 自动跑 verify:emerge，再跑单测 + 契约测试 + 实时侧车契约测试
```

打包（应用版本号统一以根目录 `package.json` 的 `version` 为准）：

```bash
npm run dist                          # = node _pkg/pack.js：同步并校验侧车 → 产出 dist/FrameGlean-win32-x64/，清洗包内 .env
python _pkg/make-zip.py               # 生成免安装 zip 到 E:\涌现\发布（或指定参数 / FG_RELEASE_DIR；也可 cd _pkg 执行）
makensis _pkg/installer.nsi           # 生成 NSIS 安装包（需在 _pkg 目录内执行 makensis installer.nsi，保证相对路径 ..\FrameGlean\* 正确；需要 NSIS 3）
```

`bin/`（ffmpeg、ffprobe、yt-dlp、whisper.cpp）与 `models/`（语音模型）不进版本库，构建前需按 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) 的目录结构放好。发版前请同步 `_pkg/installer.nsi` 的 `APP_VERSION` 与 `VIProductVersion`，并用新文件名输出、不覆盖已发布的 Release 资产。

内置浏览器侧车是独立 Node 项目（默认从 `E:\涌现\项目\涌现浏览器` 同步，可用 `EMERGE_SRC` 指定），同时支撑「爆款库内置采集」与「AI 工作台 / ego(lite) 空间」；`_pkg/pack.js` 会先运行 `_pkg/sync-emerge.js` 把它同步到 `emerge-browser/`（含清理陈旧文件与 SHA-256 校验）并作为 `extraResource` 打进 `resources/emerge-browser`；只有 `playwright-core` 随包，浏览器用系统 Chrome/Edge。改了侧车 `src/` 后务必先执行 `node _pkg/sync-emerge.js` 再运行开发版或测试。宿主侧架构分层与测试细节见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。侧车测试目录还带有 FrameGlean 联动测试（如 `npm run test:frameglean-ai`、`npm run test:frameglean-ai-err`、`npm run test:spaces`、`npm run test:agent-e2e`；后三个 UI 测试支持 `FG_PACKAGED=1` 测安装版、`FG_EXE` 指定绿色版）。提示音 WAV 由 `python build/make-sounds.py` 生成到 `assets/sounds/`。

### Android

需要 JDK 17、Android SDK（platform 35、build-tools 35.0.0）、NDK 28.2.13676358，工程在 `android/`（Kotlin + Jetpack Compose）。

```bash
cd android
./gradlew assembleRelease        # 产出 app/build/outputs/apk/release/app-release.apk（arm64-v8a）
./gradlew testDebugUnitTest      # 76 个单元测试（含 Robolectric Compose UI、MockWebServer 协议测试）
```

- 签名配置在 `android/keystore.properties`（`storeFile` / `storePassword` / `keyAlias` / `keyPassword`），`release.keystore` 与 `keystore.properties` 均不入库；缺失时 release 构建自动退回未签名。
- release APK 内置 `lib/arm64-v8a/`（ffmpeg-kit + `libframeglean_asr.so`）与 `assets/ggml-base-q5_1.bin`（base 语音模型），体积约 108 MB。
- 其余语音模型（small 及以上）在应用内「在线更新」按需下载。
- 在本机便携工具链环境（`E://涌现//工具//frameglean-android//env.sh`）下用 `source .../env.sh` 后执行 `fgtest` 跑单测（不要用裸 `gradle test`，JDK17 @argfile 编码会导致找不到 `GradleWorkerMain`），用 `fgbuild assembleRelease` 打签名包。
- `android/app/build.gradle.kts` 的 `versionName` / `versionCode` 按手机端独立节奏递增（当前 v2.4.0 = `20400`；桌面端为 v2.2.2）。离线 Robolectric 路径支持 `-ProbolectricDir` > `ROBOLECTRIC_DIR` 环境变量 > 默认工具目录。
- Android 更新检查查询 GitHub `/releases` 列表（含预发布版）并筛选带 Android arm64 APK 的版本（`releases/latest` 只返回正式版 Windows，会漏掉 Android 预发布）；下载 APK 后校验 `SHA256SUMS`，通过 `FileProvider` 调起系统安装（首次需授予「安装未知应用」权限）。
- 应用默认禁止公网明文 HTTP（`networkSecurityConfig`），仅放行 `127.0.0.1` / `localhost` / `10.0.2.2` 供本机 Ollama `http://127.0.0.1:11434/v1` 使用。

## 更新日志

见 [CHANGELOG.md](CHANGELOG.md)。

## 致谢

- 界面设计语言参考 [FlClash](https://github.com/concord-net/FlClash) 与 [prism_ui](https://github.com/chen08209/prism_ui)。
- 内置 [ffmpeg](https://ffmpeg.org/)、[ffprobe](https://ffmpeg.org/)、[yt-dlp](https://github.com/yt-dlp/yt-dlp)、[whisper.cpp](https://github.com/ggml-org/whisper.cpp)。

## 许可

以 [GPL-3.0](LICENSE) 协议发布，并附有署名要求：分发本软件或其修改版本时，须标明原仓库地址 https://github.com/luofu125/frameglean ，并同样以 GPL-3.0 协议提供源代码。

## 免责声明

- **软件性质**：本软件是一款本地视频处理工具，仅提供链接提取、文案提取、转码剪辑与内容工作台等本地工具功能，不提供任何视频托管、下载代理或内容服务。
- **使用说明**：任何人基于本软件开展的商业活动（付费分发、捆绑销售或作为商业服务的组成部分）与本软件的开发者无关，开发者不为其提供背书、支持或担保。你须自行遵守所在国家或地区的法律法规，因违法使用本软件产生的后果由你自行承担。
- **用户责任**：你应自行确认使用本软件在你所在国家或地区是合法的，并对使用本软件的全部行为及其后果独立承担法律责任。你通过本软件下载、处理、发布的任何内容，其版权、授权与合规性由你自行负责。
- **第三方内容**：通过本软件访问的第三方网站、平台接口、链接、媒体内容及外部资源均由第三方提供，开发者无法也不会对其合法性、准确性、安全性和可用性进行审查或担保。因使用第三方内容导致的任何损失，由你与第三方自行解决。
- **无担保声明**：本软件按“现状”和“可用”的原则提供，不附带任何明示或默示的担保。
- **责任限制**：在适用法律允许的最大范围内，开发者及所有贡献者均不对因使用或无法使用本软件而产生的任何直接、间接、偶然、特殊、惩罚性或后果性损害承担责任。
- **数据收集与隐私**：本软件不会收集或上传你的文件、链接、字幕、工作台数据、配置或日志，这些数据仅保存在你的设备本地；仅在您使用相应功能时访问外部网络（解析链接、更新 yt-dlp、下载语音模型、AI 拆解、内置浏览器采集打开原文链接）；未集成任何数据统计或崩溃上报服务。内置浏览器采集的登录态与截图仅保存在本机 `%APPDATA%\FrameGlean`，本地视觉模型（如启用）通过本机 `127.0.0.1` 的 llama-server 调用，不上传图片。
- **声明变更**：本声明可能随版本更新而修订，以每个版本附带的内容为准。
- **与开源协议的关系**：本声明是对软件性质、风险与责任的说明，不是 GPL-3.0 之外的附加条款（署名要求除外）；两者不一致时，以 GPL-3.0 为准。
