# Changelog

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
