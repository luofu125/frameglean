# 拾帧 FrameGlean

一个面向 Windows 的本地视频处理桌面工具：链接提取、文案提取、常用转码剪辑与内容运营工作台。
全部转码由本地 ffmpeg 完成，不依赖任何外部运行环境。

界面按 **FlClash / prism_ui 设计语言**：Material You 色彩（铜色种子经 HCT 生成暗色色板）+ 表面层级 + 超椭圆圆角 + 物理动效。

---

## 界面语言

界面按 **FlClash / prism_ui 设计语言**：Material You 色彩 + Apple 式交互。设计令牌集中在 `renderer/styles.css` 顶部 `:root`。

**色板**：铜色种子 `#CE8B59` 经 HCT 生成整套暗色色板（prism_ui vivid 规则：强调色 tone 夹取 50–75、中性色 chroma ≤ 3、表面层级 tone 6/15/21/27）。

| 令牌 | 值 | 用法 |
|---|---|---|
| `--md-primary` / `--md-on-primary` | `#D79360` / `#301400` | 铜色强调 / 其上的文字 |
| `--md-primary-container` | `#6C3A0E` | 铜色容器（标签、选中态） |
| `--surface-page` | `#171310` | 页面底（tone 6） |
| `--surface-card` | `#292522` | 卡片（tone 15） |
| `--surface-block` | `#37322F` | 块 / 分组（tone 21） |
| `--surface-inset` | `#443F3C` | 内嵌元素（tone 27） |
| `--md-on-surface` / `--md-on-surface-variant` / `--md-outline` | `#FFF4EF` / `#D7C3B6` / `#9F8D82` | 三级文字 |
| `--md-outline-variant` | `#4D4541` | 分隔线 |
| `--md-error` / `--md-success` / `--md-warning` | `#FFB4AB` / `#3FD060` / `#FF9A49` | 状态色 |
| `--shape-xl` / `--shape-md` / `--shape-full` | 24 / 16 / 1000 px | 圆角刻度（超椭圆 `corner-shape:squircle`） |
| `--fs-*` / `--lh-*` / `--fw-*` | 规范字号表 13 档 | display 40 → caption2 11 |
| `--ease-*` / `--dur-*` | M3 曲线与时长 | 200ms 通用、150ms 按压 |

三条纪律：

1. **中性色打底**——90% 面积是带微色相（chroma ≤ 3）的暖棕中性色；铜色只出现在选中态、开关、进度、主操作、图表线。
2. **所有圆角都是超椭圆**——卡片 24/28、分组 26、输入 16、胶囊 full，全部配 `corner-shape:squircle`。
3. **玻璃只用于悬浮层**——toast / 气泡 / 拖放遮罩用 `backdrop-filter: blur()` + 1px 高光描边近似。

`prefers-reduced-motion` 下全部动效降到 0.01ms。

---

## 快速开始

**已打包的成品**在 `E:\视频提取\`，双击里面的 `FrameGlean.lnk` 或
`FrameGlean\FrameGlean.exe` 即可，不需要 Node 环境。

源码状态下调试，双击 **`启动.bat`**。首次运行会自动安装 Electron 运行环境（约 1–2 分钟），之后秒开。

也可以把视频文件直接拖到 `启动.bat` 上，或用命令行：

```bat
启动.bat "D:\素材\a.mp4"
```

### 环境要求

| 项目 | 要求 | 说明 |
|---|---|---|
| 系统 | Windows 10 / 11 x64 | 已在 Windows 11 验证 |
| ffmpeg | **已内置**（`bin\ffmpeg.exe`） | 找不到内置才回落到 PATH |
| Node.js | 仅首次安装依赖时需要 | 运行时可不需要 |

打包版把 `ffmpeg.exe` / `ffprobe.exe` 一起放进 `resources\bin\`，目标机器装不装 ffmpeg 都能跑。
源码调试时若 `bin\` 里没有，才需要 `winget install Gyan.FFmpeg`。

---

## 功能一览

按处理对象分为 1 个 Agent 工作台 + 17 个视频工具 + 4 个内容运营页签（另含「关于」，共 25 个 `TOOLS`）：

| 分组 | 工具 |
|---|---|
| Agent | AI 工作台（涌现浏览器侧车 · ego(lite) 并行空间 / 接管 / 后台静音与完成提示音，默认首页） |
| 链接 | 链接提取 |
| 分析 | 媒体信息 |
| 分析 | MD5 校验 |
| 提取 | 文案提取（本机 whisper，离线） |
| 提取 | 提取音频 |
| 提取 | 提取帧 |
| 提取 | 提取封面 |
| 转换 | 视频压缩 |
| 转换 | 格式转换 |
| 转换 | 转 GIF |
| 画面 | 画面裁剪 |
| 画面 | 旋转镜像 |
| 画面 | 去水印 / 去台标 |
| 画面 | 添加文字 |
| 画面 | 画中画 / 叠加 |
| 时间 | 剪辑片段 |
| 时间 | 变速 |
| 时间 | 配乐 / 混音 |

**暂未支持**：AI 抠像、人脸特效、滤镜面板，桌面端暂无对应能力，后续按需评估。

---

## 使用说明

### 载入文件
- 点击左上角文件卡片，或直接把文件拖进窗口
- 支持多选：选中多个文件后，一次处理会**依次对每个文件执行同一套参数**
- 载入后可在预览区直接播放、拖动进度条定位

### 链接提取

把分享链接或整段分享文案粘进输入框，点「解析链接」（或 `Ctrl+Enter`）。程序会自动从文案里抠出 URL、展开短链、识别平台，解析出可下载的直链。

**解析成功后视频会直接在预览区播放**，可以拖进度条、调音量。点「下载视频」才落盘。

支持情况：

| 类型 | 支持度 | 说明 |
|---|---|---|
| 媒体直链 `.mp4` / `.m3u8` / `.mp3` | 可靠 | 直接下载 |
| B 站 | 可靠 | 走公开接口，无需登录，通常 720P |
| 抖音 | **可用** | 页面内实时截流，音视频自动合成 |
| 其他站点 | 兜底 | 先解析 HTML，再退回页面截流 |

整段分享文案可以直接粘（`3.38 iPk:/ … https://v.douyin.com/xxx/ 复制此链接…` 这种），程序会自己抠链接。

#### 解析链路（四级，按站点换顺序）

顺序不是固定的，按链接性质自动选：

| 链接类型 | 顺序 |
|---|---|
| 媒体直链（`.mp4` / `.m3u8` …） | 内置识别，秒回，不起子进程 |
| 抖音 | 页面截流 → yt-dlp → 自定义 |
| 其他站点 | **yt-dlp** → 内置通用抓取 → 页面截流 → 自定义 |

1. **内置 HTTP 解析** —— 最快，直链 / B 站 API / 抖音仍带 `_ROUTER_DATA` 的情况走这条。
2. **yt-dlp** —— 内置 `bin/yt-dlp.exe`（2026.12.06，**1754 个 extractor**）。给的是结构化的标题、清晰度、`http_headers`，比通用抓取准得多，所以非抖音站点优先走它。只挑 `http(s)` 单文件流，m3u8/dash 分片一律跳过——`downloader.js` 只会 Range 拉单个文件；实在只有分离流时返回 `videoUrl` + `audioUrl`，交给主进程用 ffmpeg 合。
3. **页面内实时截流** —— 在隐藏窗口里把页面完整跑一遍，让页面自己算签名、自己发请求，我们从网络层把真正的媒体地址截下来。**不逆向任何签名、不依赖第三方接口。**
4. **自定义解析服务** —— 全部失败时的兜底，契约见下。

抖音为什么不优先走 yt-dlp：它需要 cookie，页面截流那套反而更稳，所以 yt-dlp 只在抖音失败后兜底，避免先白等十几秒。

`app:info` 的 `ffmpegVersion()` 带进程内 Promise 缓存（整个进程只跑一次 `ffmpeg -version`），其余只做 `existsSync`；`yt-dlp --list-extractors` 要 3 秒，不塞在首屏（实测会导致早期点击被 `selectTool('info')` 覆盖，左侧高亮和内容对不上）。站点数走独立的 `ytdlp:sites` 通道，渲染完再补。标题栏与侧栏底部自 2026-12-27 起**不再显示 ffmpeg 路径/版本**，统一放到「设置 → 环境与路径」。

升级 yt-dlp 不需要重新打包：覆盖 `resources\bin\yt-dlp.exe` 即可。

#### 预览播放（三条通道 + stream:// 代理）

解析出来的直链**不能直接塞给 `<video>`**——抖音/YouTube CDN 校验 `Referer`/`UA`，而 HTML5 播放器无法自定义请求头。主进程注册了 `stream://` 协议代取：

```
stream://media?u=<encodeURIComponent(直链)>&r=<Referer>&ua=<User-Agent>
```

- 主进程（Node `fetch`/undici）带上 `Referer`/`UA` 去取，把 `Range` 原样透传，所以能拖进度条；响应带 `Access-Control-Allow-Origin: *`，CSP `connect-src` 放行 `stream:`，渲染层也能 `fetch(stream://)` 读流
- 应用启动时清掉宿主注入的 `HTTP(S)_PROXY` 等环境变量：`yt-dlp` 子进程与 `stream://` 代理必须走同一出口。否则 yt-dlp 经 env 代理解析出的 googlevideo 直链带 `ip=` 锁定参数，直连会被 416/403 拒绝（2026-12-27 修复）。不要改用 `net.fetch`——Chromium 网络栈的 IPv4/IPv6 出口选择与 yt-dlp 常不一致，同样 403
- 媒体 `error` 会显示到状态栏/标签，不再无声卡住

**预览通道**（`playResolved` 调度，设置里可选自动/强制）：

1. **A 本地合流（默认优先）**：yt-dlp 额外返回 `preview`（720p H.264 + AAC 两条 fMP4 流，`avc1.*` + `mp4a.*`）；渲染层建一个 `MediaSource` + 视频/音频两个 `SourceBuffer`，同挂一个 `<video>`（单时钟，天然音画同步，不启 ffmpeg）。读流经 `stream://`，按 MP4 box 切分（`ftyp+moov` 初始化段 / 每个 `moof+mdat` 媒体段），缓冲领先 >45s 暂停预读；未缓冲区间拖动自动切到通道 C 从目标时间继续
2. **C 双流从属同步（兜底 / 可选）**：video 为主、audio 为从；video `waiting/stalled` 立即暂停音频；rAF 漂移控制（>750ms 直接定位、>60ms 用 ±8% 播放速率平滑追帧）；两侧缓冲就绪才开播。抖音等没有 `preview` 的分离流走这条；有 `preview` 时也用 720p 预览流
3. **B 直连代理（单文件 / HLS）**：单文件直链直接 `stream://`；HLS/m3u8 先 `ffmpeg` 转封装成本地 mp4（`media:remux`）再播

**下载与预览设置**（`config.json`，`config:get` / `config:set` 统一校验夹取）：

```json
{
  "download": { "maxThreads": 16, "startThreads": 6, "chunkKB": 0, "autoExpand": true },
  "preview": { "channel": "auto" }
}
```

- `maxThreads` 1–32（`downloader.fetchToFile` 的并发上限，慢速自动扩容也封顶在此）；`startThreads` 1–max；`chunkKB` 0=自动（按上限反推 4 块/线程），256–8192 手动分片；`autoExpand=false` 关闭慢速扩容
- `preview.channel`：`auto | merge | dual | proxy`（自动 / 本地合流 / 双流同步 / 直连代理）

#### 关于抖音（重要）

抖音的分享页**已经不再内嵌视频数据**。2026 年抓取验证：`window._ROUTER_DATA` 里只剩 `itemId`，`play_addr` / `item_list` / `douyinvod` 全部为空；`iesdouyin.com/share/video/...` 直接渲染成「抱歉出错了 请尝试在抖音内观看」；详情接口 `aweme/v1/web/aweme/detail/` 需要 `a_bogus` 签名，无签名直接 403。

**但桌面站 `www.douyin.com/video/<id>` 是能正常播的**——它的 JS 自己算得出签名。所以程序的做法是：开一个隐藏窗口加载这个页面，`session.webRequest` 挂上去，页面播放器一旦请求视频流就被截获。

两个必须处理的细节：

- **音视频是分离的。** 抖音 PC 端用 DASH，视频流（`media-video-avc1`）和音频流（`media-audio-und-mp4a`）是两条地址，只下视频会得到无声文件。程序会分别截取两路，下载后用 `ffmpeg -c copy` 无损合成。
- **单连接下载极慢。** 实测单连接只有约 120 KB/s（61MB 要下 8 分钟）。CDN 支持 Range，改成 6 路分段并发后实测 **35~42 MB/s**，同一个文件 1.5 秒下完。
- **不同边缘节点速度差 20 倍。** `v26-web` 节点能到 40 MB/s，`v11-weba` 只有 1.5 MB/s。下载器会持续监控速度，低于 1.5 MB/s 就自动把连接数从 6 加到 12（上限 16），新连接直接参与抢未完成的块。

已知边界：

- 需要登录 / 已删除 / 有验证码的作品会失败，重试即可（页面态会缓存，第二次通常更快）。
- 截到的地址带时效（`l=` 参数），**解析后要立即下载**。
- 拿到的是网页端画质（如 1024×576），不是原片；要原片得走解析服务。

#### 自定义解析服务（可选兜底）

除了内置解析，程序也支持接入自己的解析服务作为兜底：客户端把原始链接发给解析服务，服务端返回直链，客户端只负责下载。

在「链接提取」页展开「解析服务设置」，填入接口地址即可：

```
GET {endpoint}?url=<encodeURIComponent(原始链接)>

响应可以是 JSON（任意嵌套，程序自动递归查找直链，优先匹配 .mp4 / douyinvod / aweme/v1/play）
也可以是纯文本（里面含一个 http 链接即可）
```

配置保存在 `%APPDATA%\FrameGlean\config.json`。前两级都失败时才回退到该服务，各层的错误会一起返回，便于定位是哪一层的问题。

**几个实际限制：**

- B 站直链带时效（约 2 小时）且绑定请求 IP，**必须解析后立即下载**。
- B 站部分内容（充电专属、地区限制、大会员画质）取不到流，会返回明确错误。
- 快手、小红书、视频号等站点是 JS 动态渲染，通用解析大概率失败——这类同样建议走解析服务。
- 工具只做下载，不做任何内容加工；**请自行确认下载内容的授权范围**。

### 时间区间
「剪辑片段」的起点/终点可以手填，也可以把播放头拖到位置后点 **起点取当前 / 终点取当前**。

### 去水印
切到「去水印」工具后，**直接在预览画面上按住鼠标拖拽框选**区域，四个数值框会同步更新。框选范围会实时显示为红色矩形。

> `delogo` 是通过周围像素插值来"抹掉"区域的，对纯色背景效果最好；复杂纹理上会留下模糊痕迹。这是算法本身的限制，不是实现问题。

### 文案提取

把视频里的说话内容转成带时间轴的字幕文案，全程离线。

1. 左侧选「文案提取」，粘链接或直接用已载入的本地文件
2. 点「解析文案」，界面切到独立视图，先转圈跑完四步：准备 → 分析 → 转录 → 完成
3. 出结果后右上角三个圆钮：**复制字幕**、**双语对照**、**字幕下载**

**引擎是内置的 whisper.cpp**（`bin/whisper/whisper-cli.exe` + `models/ggml-*.bin`），
不需要 Python、不需要 pip、不联网。开发机上如果没放内置引擎，会自动退回本机的
`openai-whisper`（此时才需要 `pip install -U openai-whisper`）。

模型按名字匹配：`models/` 里放什么，界面的「模型」下拉框就列什么。
默认随包的是 `ggml-base-q5_1.bin`（约 60 MB）；`small`（181 MB）及以上模型不随包，
在「在线更新 → 语音模型」里按需下载（`asr:downloadModel`）。

线程数取 `min(16, CPU 核数)`。32 核实测：96 秒音频 7.7 秒跑完（默认 4 线程时 14.7 秒）。

输出格式与 `E:\字幕` 里的样例一致，每段以时间轴开头、空行分隔：

```
【00:00:00,080 - 00:00:02,580】
呃欢迎 color os 的晨曦老师啊
```

双语对照会对同一段音轨再跑一次 `translate` 产出英文，列表里以灰色副行显示，导出时接在中文下一行。

> 说话人分离（`[说话人1]` / `[说话人2]`）需要额外的声纹聚类，whisper 本身不做，所以这里不输出。要那份带说话人的格式，得再接 pyannote 之类的模型。

### 内容工作台

把「刷对标 → 存爆款 → 拆结构 → 复刻文案 → 管素材 → 复盘」这条运营链路搬进客户端。左侧「内容」分组，四个页签。

**和文案提取是打通的**：whisper 出结果后点顶栏那颗星，口播原文直接进爆款库，不用再手打：

```
文案提取 → 星星 → 爆款库(vt_*) → 复制拆解提示词 → 粘给 AI → 贴回五段
        → 复制复刻提示词 → 粘给 AI → 贴回复刻稿(dr_*) → 存为素材(mt_*) → 看板推进
```

| 页签 | 干什么 |
|---|---|
| 爆款库 | 存爆款 + 口播原文 + 五段拆解（①结论 ②人群 ③场景 ④框架 ⑤表达）+ 复刻稿 |
| 素材管理 | 四阶段看板 `待拍摄 → 待剪辑 → 待发布 → 已发布`，只前进或回退一格 |
| 对标账号 | 5-15 个同赛道账号，每个账号下挂本地样本 |
| 数据复盘 | 拆解覆盖率 / 平均点赞 / Top3 / 素材阶段分布 / 本周该做的事 |

**AI 部分不做 API 调用**，走「复制提示词 → 粘贴结果」：提示词原文照抄自 `E:\内容工作台\内容工作台.md`，只是把占位符换成真实数据（原文、拆解、目标字数 = 原文字数 × 1.02）。好处是不用配 Key、不联网、模型随便换，坏处是要手动来回贴——对这个使用频率（一天几条）是划算的。

数据落在 `文档\内容工作台\`，`state.json` 是唯一数据源，其余是 Obsidian 风格的 Markdown 镜像：

```
内容工作台/
├── state.json          # 唯一数据源（面板只读写它）
├── 对标账号/<账号>.md
├── 爆款库/<标题>.md      # frontmatter + 口播原文 + 五段拆解
├── 复刻稿/<标题>.md      # 字数、相似度、角度
└── 素材管理/<编号> <标题>.md   # 26-12-11-1 = 26 年 12 月 11 日第 1 条
```

镜像每次保存整体重写，并删掉已删除条目对应的旧 md（改名不会留孤儿）。**md 是给人看的**，直接用 Obsidian 打开整个文件夹即可；删 md 不丢数据。

相似度是中文二元组字面重合度，只用来判断「有没有整句照抄」，改写型复刻天然偏低（5%-15% 是正常的），别当硬指标——「字数超过原文」和「框架一致」才是硬要求。

> 界面里**不要用 `alert`/`prompt`**：它们会阻塞渲染进程，CDP 自动化会直接卡死。统一走 `wbToast()` 浮动提示 + 表单内联输入。

### 在线能力

两块：**刷新数据**（内容工作台）和**在线更新**（分析 → 在线更新）。

**刷新数据**走 `yt-dlp -J` 读线上元数据，把标题、作者、点赞/评论/收藏/转发写回爆款库。

- 只有拿到**正数**才覆盖，不会把用户手填的值冲成 0
- 很多站点只给标题和作者（AcFun 就没有点赞），这时明确返回「没有互动数」，不假装成功
- 单条 5~25 秒（要拉整页），批量刷新走串行 + 进度事件，别指望几十条几秒钟刷完
- 失败会把 `refreshError` 记在条目上，详情页直接显示，不用翻日志

**在线更新**：

| 能力 | 实现 |
|---|---|
| yt-dlp 升级 | 官方 `-U`，只替换 `resources\bin\yt-dlp.exe`；完成后作废版本缓存 |
| 语音模型 | 从 `hf-mirror.com` 下 `ggml-*.bin` 到 `resources\models\`，下完自动出现在模型下拉框 |

模型下载踩过的坑（都已在代码里处理）：

1. **hf-mirror 会 302 到 xet CDN，那边按 IP 限速，偶发 429**。要带浏览器 UA，并对 429/5xx 做 3 次退避重试。
2. **必须加空闲看门狗**。`fetch` 没有超时，连接卡住会永远挂着（表现为下载按钮一直转、没有任何输出）。用 `AbortController` + 每收到一块数据就重置的 30 秒定时器。
3. **速度要用「累计字节 / 累计耗时」**，别用瞬时差值。慢链路上第一秒常算出「剩 263 分钟」，改成累计平均后是「剩 52 分」，至少不离谱。
4. **先写 `.part` 再改名**，中断不会留下能被误用的半截模型。

镜像速度波动很大（10 KB/s ~ 几 MB/s），所以进度条必须同时给百分比、已下载/总量、速度和剩余时间。

### 一键拆解（AI 可选）

不配 AI 也能用（复制提示词手贴）；配了就能一条龙：**下载 → 抽音轨 → 转录 → AI 拆解 → 自动填五段 → 保存**。

接口按 OpenAI 兼容格式走（`/chat/completions`），所以智谱、DeepSeek、硅基流动、Ollama 都能直接接：

| 服务 | baseUrl | model | 成本 |
|---|---|---|---|
| 智谱 | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.7-flash` | 免费 |
| DeepSeek | `https://api.deepseek.com/v1` | `deepseek-flash` | 约 1 分/条 |
| 硅基流动 | `https://api.siliconflow.cn/v1` | `Qwen/Qwen2.5-7B-Instruct` | 有免费额度 |
| Ollama | `http://127.0.0.1:11434/v1` | `qwen2.5:7b` | 免费，吃本机算力 |

Key 只存主进程的 `config.json`，`ai:config` 只回传打码后的 `keyHint`，**不把明文 Key 交给渲染层**。

**DeepSeek 也改过名**：官方现在的模型是 `deepseek-flash`（DeepSeek-V4.1-Flash-1017，1M 上下文）和 `deepseek-v4-pro`。
`deepseek-chat` / `deepseek-reasoner` 是旧别名，还能调通，但官方模型表里已经不再列，新代码别用。
价格：flash 输入 1~2 元/百万、输出 4~8 元/百万（空闲/高峰），拆一条约 1 分钱。

**智谱的模型名会变**：`glm-4-flash` 这个裸名字已经失效，现在是 `glm-4.7-flash`（免费，200K 上下文）。
再往下还有 `glm-4.5-flash`、`glm-4-flash-250414`，都免费。填错名字 API 会返回「模型不存在」，
但错误信息被包在 `error.message` 里，所以 `aiChat` 要把 `j.error.message` 提出来给用户看，不能只报 HTTP 状态码。

**智谱 Flash 默认开深度思考**：思考内容进 `reasoning_content`、正文进 `content`，还多烧一倍 token。
所以对 `bigmodel.cn` 域名显式发 `thinking: {type:'disabled'}`；这个字段别家不认，只在智谱域名下加。
解析回复时按 `content → text → reasoning_content` 依次兜底。

两个实现要点：

- **`parseFive()` 按 ①~⑤ 切段，并剥掉「一句话结论：」这类小标题**。模型输出格式不会完全稳定，切不出来时把原始回复带回前端，而不是假装成功。
- **全自动流水线在主进程跑**，渲染层只看 `wb:auto` 事件。没文案时先 `ytdlp.resolve` 拿地址 → `asr.extractAudio` 直接从远程地址抽音轨（ffmpeg 能吃 http/HLS，不必先落盘整段视频）→ `asr.transcribe` → 再调 AI。

### 统一设置（`renderer/settings.js`）

入口：侧栏底部大号「设置」按钮 `#settingsBtnSide`（右上角已改为 `ego(lite)` 切换器 `#egoSwitchBtn`；AI 页内「设置 → AI 模型」链接可调 `openSettings('ai')`），调用 `openSettings(tab)` 打开 `#setMask` 模态框；支持 `Escape` 关闭。7 个页签（`SET_TABS`）与后端存储一一对应：

| 页签 id | 标题 | 覆盖的配置与 IPC | 持久化位置（`%APPDATA%\FrameGlean\config.json`） |
|---|---|---|---|
| `general` | 通用 | 语言 `setLanguage('zh'|'en')`、自动更新 `config:set({autoCheckUpdate})`、默认保存位置 `getDirs()` / `pickDir('video'|'sub')` / `openPath` / `setConfig({videoDir|subDir:''})`、关于页跳转 | `language`、`autoCheckUpdate`、`videoDir`、`subDir` |
| `agent` | Agent 与提示音 | `setConfig({agent})`（主进程 `normAgent` 校验：soundEnabled/sound/volume/onlyBackground/notifyOnError/desktopNotify/startOnAi/maxConcurrent/chromePath），`window.agentHub.playSound` 试听 | `agent.{soundEnabled,sound,volume,onlyBackground,notifyOnError,desktopNotify,startOnAi,maxConcurrent,chromePath}` |
| `ai` | AI 模型 | `aiConfig()` / `aiConfig(patch)`（Key 留空不带 `apiKey` 字段即保留旧值；掩码 `keyHint` 回显；`aiChat({override})` 测试当前表单） | `ai.{baseUrl,model,apiKey,preset}` |
| `parse` | 链接解析 | `setConfig({customEndpoint})` | `customEndpoint` |
| `download` | 下载与预览 | `setConfig({download,preview})`（与链接提取页折叠面板共用 `normDownload` / `normPreview`） | `download.{maxThreads,startThreads,chunkKB,autoExpand}`、`preview.channel` |
| `browser` | 内置浏览器与视觉 | `emergeVision()` 状态检测 + `setConfig({vision,agent})`（`normVision` 规范化 12 个字段；`agent.chromePath` 可点「浏览…」走 `dialog:openBrowserExe` 选 chrome.exe） | `vision.*`（映射为侧车 `VISION_*` 环境变量）、`agent.chromePath`（映射为侧车 `CHROME_PATH`） |
| `env` | 环境与路径 | `info()` 展示 ffmpeg/ffprobe/yt-dlp 路径、ffmpeg 版本（`app:info` 的 `version`）、appVersion、userData（均可复制）+ 更新 yt-dlp + `wbState()` / `wbPick()` / `wbOpen()` 管理工作台目录 | 工作台目录写 `workbenchDir`；其余为只读诊断 |

**侧车重启时机**：`ai:config` 带 patch 保存、`config:set` 含 `vision`、或 `config:set` 的 `agent.maxConcurrent` / `agent.chromePath` 发生变化时，主进程调 `EmergeBridge.restartIfIdle()`——先查 `/healthz` 的 `activeRuns` / `queuedRuns`，为 0 才 `stop()`（下次调用由 `ensure()` 用新 env 懒启动），有任务在跑则不动，避免打断正在执行的 AI 任务或采集。提示音开关/音效/音量等纯前端配置**不重启侧车**，保存即由 `agentHub.cfg` 立即消费。注意 `.set-num` 必须用 `#setContent input.set-num` 优先级覆盖全局 `input[type=number]{width:100%}`，否则 flex 行里的数字输入框会撑满并把说明文字挤成单字竖排。

`renderer/index.html` 加载顺序：`i18n.js` → `settings.js` → `ai.js` → `ai-space.js` → `app.js` → `agent-hub.js`（`agent-hub.js` 最后加载，`selectTool` / `aiUI` / `openAiSpaceWindow` 等全局函数均已就绪，自启全局监控与 `ego(lite)` 面板绑定）。`selectTool('ai-browser')` 时隐藏 `stage` 与 `workHead`，给 `.work` 加 `ai-mode` 整页布局，`renderCustom` 分派 `renderAiBrowser()` 隐藏 `formFoot` 并把 `.ai-root` 渲染进 `#formPane`；切到其他工具时 `aiOnLeave()` 停轮询并调 `aiSpaceOnLeave()` 停滚轮节流，保留 `aiUI` 现场（切回时恢复当前视图并重启轮询）。

### AI 工作台、ego(lite) 切换器与后台提示音（`ai.js` / `ai-space.js` / `agent-hub.js`）

形态参考 ego lite 的核心思想：**你和 AI 在同一个系统里并行工作**——人在前台用自己的界面（或「我的窗口」），AI 在各自独立 Space 里后台干活；随时能切换窗口、看哪个 Space 有 AI 在跑、接管或停止。

```
agent-hub.js（常驻全局，不随 selectTool 销毁）
  ├─ #egoSwitchBtn（右上角 ego(lite)）→ #egoPanel 非模态切换面板（工具台 / 我的窗口 / 各空间缩略图与状态）
  ├─ #agentPill（非 AI 页的后台任务胶囊 + #agentPillPop 任务列表）与 #agentToasts（右上角完成卡片）
  └─ 后台监控：window.api.emergeAiMonitor()（侧车未运行只探测健康，不拉起侧车）→ 终态 diff → playSound() / 通知

ai.js (aiUI.view = 'spaces' | 'new' | 'run' | 'space')
  └─ view='space' 交给 ai-space.js（窗口标签条、实时截图、坐标点击/滚轮/键盘转发、接管与交还）

window.api.emergeAi* (preload.js)
  → main.js IPC：emerge:aiStatus / aiMonitor / aiRuns / aiRun / aiCreate / aiCancel / aiResume / aiSpaces
     + emerge:aiSpaceCreate / aiSpaceInput / aiSpaceTakeover / aiSpaceHandback / aiSpaceActivate / aiSpaceClose
  → EmergeBridge (emerge.js)：_request() 先 ensure() 懒启动侧车，再 fetch loopback HTTP；space 附带 shotUrl
  → emerge-browser（ELECTRON_RUN_AS_NODE=1，随机端口，仅 127.0.0.1；Chrome 加 --mute-audio）
     原有 runs/spaces/collect API + 空间控制：
       POST /api/spaces（人工窗口）、GET|DELETE /api/spaces/:id、GET /api/spaces/:id/screenshot（JPEG）、
       POST /api/spaces/:id/input（AI 运行时未接管 409；click/dblclick/wheel/type/press/goto/back/forward/reload）、
       POST /api/spaces/:id/takeover、POST /api/spaces/:id/handback、POST /api/spaces/:id/activate
```

核心机制要点：

- **模型来源与并发**：侧车启动时由 `emerge.js` 注入 `config.json` 的 `ai` → `LLM_*`（`LLM_PROVIDER=openai` 当 `baseUrl` 与 `model` 齐备）与 `agent.maxConcurrent` → `MAX_CONCURRENT_RUNS`（默认 3）；`agent.chromePath` 非空时 → `CHROME_PATH`（侧车找浏览器的第一优先级候选，空白不注入）。先清宿主 `LLM_*` 变量。`provider='demo'` 走离线演示策略。
- **创建参数**：`emerge:aiCreate` 传 `{ goal, url?, provider: 'openai'|'demo', max_steps: 1..60, keep_open }`。`keep_open`（侧车默认 `false` 兼容旧测试，FrameGlean 默认勾选传 `true`）使任务完成时只保留当前结果页并设 `ownership='user'`（`tools.mjs` `finish` 的 `keepOpen` 兜底 + `manager._closeSpace` 非 finish 路径的 `effectiveKeep`）。
- **接管与续跑（不抢鼠标、不破坏工具配对）**：`manager.takeOverSpace` 对运行中的会话设 `userPaused=true` 并 abort 当前模型请求（重试循环检查 `userPaused` 不再重试），`AgentSession._loop` 在每轮开始、LLM 返回后、每个工具执行前检查 `userPaused` → `_enterUserPause()` 转入 `waiting_user`。暂停发生在多工具调用批次中途时，`_fillSkippedTools` 为所有未执行 `tool_call` 补写 `role=tool` 消息（`callIds` 提前统一生成保证 id 一致），因此交还续跑（`releaseSpace` → `resume`，内部调 `space.takeOver()` 恢复原对话）不会触发 OpenAI 的孤立 `tool_calls` 400。
- **画面输入坐标**：侧车截图固定为视口尺寸（默认 1280×800 JPEG），前端 `.ai-win-viewport` 固定 `aspect-ratio:16/10`（与图像同比例、无 letterbox）+ `max-width` 自适应窗口高度留出下方键盘条；点击坐标按 `(clientX - rect.left) * naturalWidth / rect.width` 映射回原始像素。中文经 `keyboard.insertText` 输入（`type` 动作），英文单字符与 Enter/Tab/方向键等经 `press` 或 `type`。空间侧在 `run.status==='running' && ownership==='agent'` 时拒绝 `/input`（409），前端同时按 `mode`（`ai`/`stopping`/`human-takeover`/`waiting`/`user`）控制交互提示。
- **后台静音 + 只响一声**：
  - 静音来源：侧车 `chromium.mjs` 与 `collector.mjs` 启动参数 `--mute-audio`（AI 与采集浏览器都不外放网页声音），任务过程不播任何提示音。
  - 响铃来源：`main.js` `webPreferences.autoplayPolicy: 'no-user-gesture-required'` 保证后台可自动播放；`agent-hub.js` 用 Web Audio `AudioContext` 解码 `../assets/sounds/<sound>.wav`（`fetch` 走 CSP `connect-src 'self'`，`GainNode` 控音量，`decodeAudioData` 失败回退振荡器合成双音），WAV 由 `build/make-sounds.py` 合成。
  - 去重：`HUB.initialized` 首次快照把所有已存在终态 run 标记 `notified`（不补响历史）；后续每次快照只对未在 `notified` 的 `succeeded`（或开启 `notifyOnError` 后的 `failed`）处理，**先把 id 加入 `notified` 再异步播放**，`localStorage` 持久化最近 200 个 id。试听走 `preview=true` 分支只增加 `previewCount` 不增加 `soundCount`（便于自动化断言）。
- **可观测呈现（任务现场 run 视图保留）**：目标常驻顶部、状态徽章、6 项指标、分步骤工具卡片（参数/状态/耗时/返回折叠/错误红块）、原始 JSON 折叠、错误横幅、`waiting_user` 备注续跑。「窗口视图」可跳到 `space` 视图直接接管画面。
- **轮询（自适应间隔，`aiPollTick`）**：Spaces 视图并行拉 `emergeAiStatus` + `emergeAiRuns` + `emergeAiSpaces`——有运行中/排队任务时 0.9s 一轮，空闲时 1.8s；任务现场视图拉 `emergeAiRun`——`running` 0.6s、`queued` 0.65s、`waiting_user` 1.3s、未加载到 run 0.5s、终态 3s；`space` 窗口视图每 0.85s 跑一次 `aiSpacePoll`（每 2 拍刷一次空间/run 元数据 + 每拍非阻塞预加载新截图后替换 `<img>`，操作后延迟 180ms 立即补一张）。`aiPollOnce` 带 `view` / `runId` 过期响应丢弃保护；`aiSpacesSig()` / `aiRunSig()` 签名不变则不重绘动态区 DOM，避免输入框（handoff 备注）丢焦点或被清空。
- **画面与截图**：侧车返回的截图 URL（`/artifacts/<runId>/step-XX.png`）由 `EmergeBridge._abs` 转成绝对 loopback 地址，`<img>` 直接加载（CSP `img-src` 已放行 `http://127.0.0.1:*`）；标题栏地址栏文本来自事件里的最近一次 `open_url` / 当前页 URL。
- **可观测呈现**：目标常驻顶部；状态徽章映射 `queued/running/waiting_user/succeeded/failed/cancelled`；指标含步数、工具调用、模型调用、token、耗时、事件数、截图；步骤卡把 `step_start` / `tool_call` / `tool_result` / `error` 等事件归并为「AI 说明 + 多次工具调用」，失败调用红框并展示错误文本；顶部错误横幅显示 `run.error`；`waiting_user` 时显示 `handoff` 说明与备注输入框，调 `emerge:aiResume({id, note})` 续跑。
- **落盘位置**：`DATA_DIR = %APPDATA%\FrameGlean\emerge-data`（FrameGlean 侧车统一数据目录），任务记录在 `runs/<runId>/{run.json,events.jsonl,messages.json,artifacts/}`；侧车日志 `%APPDATA%\FrameGlean\emerge-sidecar.log`。

### 自定义协议：别交给系统

抖音页面里会 `window.open('bitbrowser://…')`（指纹浏览器私有协议）。
`setWindowOpenHandler` 里原来无脑 `shell.openExternal(url)`，
系统就弹「获取打开此『bitbrowser』链接的应用」，用户点错还会被带去装东西。

改成全局拦（`app.on('web-contents-created')`），只放行 http(s)：

```js
contents.setWindowOpenHandler(({ url }) => {
  if (/^https?:\/\//i.test(url)) shell.openExternal(url);
  return { action: 'deny' };
});
contents.on('will-navigate', (e, url) => {
  if (!/^(https?|file|about|devtools):/i.test(url)) e.preventDefault();
});
// 子框架/302 跳转也要拦（2026-12-27 补：抖音页内 iframe 重定向到 bitbrowser:// 仍会弹系统黑框）
const SAFE_NAV = /^(https?|file|about|blob|data|devtools):/i;
contents.on('will-frame-navigate', (d) => { if (!SAFE_NAV.test(d.url || '')) d.preventDefault(); });
contents.on('will-redirect', (d) => { if (!SAFE_NAV.test(d.url || '')) d.preventDefault(); });
```

注册在 `web-contents-created` 上而不是单个窗口，这样解析用的隐藏窗口也覆盖到；`browser-resolver.js` 的隐藏窗口另有 `setWindowOpenHandler(() => ({ action: 'deny' }))` 与同款导航/重定向拦截兜底。

顺带修了 `shell:open`：它原来只会 `shell.openPath`，传网址进来是无效的。
现在 http(s) 走 `openExternal`，其它协议直接返回 false。

### 存入即抓数据（2026-12-27 起：内置浏览器采集）

「存入爆款库」现在改为调起**内置浏览器采集**（全程无窗口）：

- 入口：`renderer/app.js` 的 `urlToViral` → `startEmergeCollect`；爆款详情页另有「内置浏览器采数据」按钮；失败面板可回退旧的「用旧方式刷新」（`wbRefresh`）。
- 侧车：`emerge.js`（`EmergeBridge`）懒启动 `resources/emerge-browser/src/index.mjs serve`（Node，随机端口；开发/打包由 `_pkg/sync-emerge.js` 从 `E:\涌现\项目\涌现浏览器` 同步），把 `%APPDATA%\FrameGlean` 下的数据目录/Profile 传给侧车；主进程退出时 `stop()` 结束侧车及其拉起的 llama-server。
- 主进程 IPC：`emerge:collect` / `emerge:state` / `emerge:action`（continue/refresh/cancel）/ `emerge:apply`（回填爆款条目，只补空或 0 值，保留已有标题/手填数据；截图留证 `%APPDATA%\FrameGlean\emerge-shots\<viralId>.png`）/ `emerge:vision`（模型健康检查）。
- 采集流程：headless 系统 Chrome/Edge（持久化 Profile `%APPDATA%\FrameGlean\emerge-profile`）打开原文链接 → 截图 → DOM 抽取 → 本地视觉模型分析（OpenAI 兼容多模态 `/v1`，`llama-server --reasoning off`）→ 字段合并。遇登录弹窗先用 `findLoginCloseInPage` 自动点右上角 ×（失败按 Esc），关不掉或仍强制登录才 `awaiting_login`，面板放大展示实时截图二维码供扫码 → `continue`。
- 字段抽取要点：抖音互动数按 `[data-e2e="detail-video-info"]` 内「赞/评/藏/转」四连数字顺序解析并排除「粉丝/获赞」；作者多候选打分（右侧作者块优先，排除评论区与「我的/首页/推荐」）；文案剥离尾部计数/举报/发布时间；视觉提示要求计数原样抄写页面字符串（如 `7.9万`）由 `parseCount` 换算。
- 旧 id 约定仍保留：新 id 用「数字后缀取最大」找（不能用字符串排序，`vt_9` 会排在 `vt_10` 前）；抓完同步 `wbUI.data`。
- 旧 `wbRefresh` 保留为回退：抖音仍只更新标题，明确提示需手动填；其余站点并发 4 刷新不变。

### 详情页内嵌播放器

爆款详情里加了「视频预览」，不用跳回「链接提取」再解析一遍。三条实现约束：

1. **不自动加载**。抖音解析要开隐藏窗口等 5 秒，进详情就自动解析会让页面像卡住。
   改成按钮触发，点击后才 `resolveUrl`。
2. **HLS 要计时**。AcFun 这类流要 `ffmpeg -c copy` 转封装，66 分钟的视频要一两分钟，
   界面不给计时就像卡死。用 `setInterval` 每秒更新「正在转封装… 12s（这条 66 分钟）」。
3. **换页必须停**。`renderForm()` 开头调 `stopInlineVideo()`，
   否则隐藏的音频轨会继续出声——用户已经离开这条视频了。

分离流（抖音 DASH）需要两条 `<video>` 各自解码，靠 `timeupdate` 对齐：
偏差超 300ms 才拉回，避免来回抖；`ratechange` / `volumechange` 也要同步到音频轨。

### 爆款库的删除与刷新

**删除**放在列表卡片上（hover 浮出 ✕），不用先进详情。两个实现约束：

- 卡片原本是 `<button>`，里面再放 `<button>` 是非法结构 → 改成 `div[role=button]` + `tabindex`，
  键盘 Enter/空格也能打开；
- 删除按钮必须 `stopPropagation()`，否则会连带打开详情页。

确认框自绘（`.wb-mask` + `.wb-dialog`），不用 `window.confirm`——原生对话框会阻塞渲染进程，
而且深色界面里弹一块浅色很难看。

**刷新**从串行改成「抖音跳过 + 其余并发 4」：

| | 之前 | 现在 |
|---|---|---|
| 10 条（6 抖音 + 4 其他） | 串行，1~3 分钟 | **3.1 秒** |

抖音跳过的原因见下一节——反正拿不到互动数，为刷个标题开 5 秒窗口纯属浪费，
而且页面截流在同一个 session 上只能串行。

**自动刷新**：进入爆款库时，若有条目超过 6 小时未更新，后台静默刷一遍（`staleHours: 6`）。
`lastAutoRefresh` 挡 10 分钟，避免每次渲染都触发。

### 抖音为什么绕不开「页面截流」

抖音这条路试过三种办法，只有最后一种通：

| 办法 | 结果 |
|---|---|
| `yt-dlp -J` | `Fresh cookies (not necessarily logged in) are needed` |
| `--cookies-from-browser edge` | `Could not copy Chrome cookie database`（Chromium 127+ 的 App-Bound 加密） |
| 自己从 Electron 会话导出 cookie（17~22 条）+ 补 `ttwid` | 仍然同样的报错 |
| 页面里读 `_ROUTER_DATA` | 不存在，抖音已改成前端拉接口 |
| 页面里读 DOM（`[data-e2e="like-count"]`） | 全是空，`body.innerText` 只有页脚 3KB |
| 递归读 shadow DOM | 0 个 shadowRoot |
| 逐个 frame 读文本 | 5 个 frame，其中一个就是 `rmc-nocaptcha`（验证码） |
| **页面内实时截流（webRequest 截媒体请求）** | **通，4.2 秒拿到 video+audio** |

结论（**旧 yt-dlp / `wbRefresh` 路线**）：抖音的视频/文案能拿，互动数拿不到——自动化环境被风控，页面挂着 `rmc-nocaptcha`，信息面板不渲染。所以：

- `wb:autoDecompose` 对抖音走 `resolveWithBrowser`，不再先跑 yt-dlp 白等十几秒；
- `wb:refresh` 对抖音只更新标题，并明确告诉用户「互动数需要手动填」，不假装成功；
- 两条路径失败时把**两边**的错误都报出来（原来只报 yt-dlp 的，页面解析的真实原因被吃掉）。

**2026-12-27 更新**：互动数改由「内置浏览器采集」路线解决——无头 Chrome 持久化 Profile 打开作品页，未登录时出现的登录弹窗只是遮罩，先自动点 × 关闭；实测无登录态即可从 DOM 读全「作者/赞/评/藏/转/文案/话题」，模型不可用时也能取数（19s 含自动关弹窗与视觉分析）。旧 `wbRefresh` 对抖音的行为保持不变。

### 拆解结果只填了一半

`max_tokens` 给小了会截断：五段里只出来 ①②，③④⑤ 是空的。三处改动：

1. `max_tokens` 3000 → 6000；
2. `aiChat` 回传 `finish_reason`，`wb:autoDecompose` 据此判断是不是被截断（`truncated`）；
3. 只解析到 2~4 段时**不再静默保存**，返回 `missing` 数组，前端提示缺哪几段，
   并把模型原始输出自动复制到剪贴板，用户可以直接粘进空框。

另外 `parseFive` 加了退化路径：模型用「1. 2. 3.」而不是 ①~⑤ 时也能切。
切段要用两个偏移量——`markPos` 定边界、`startPos` 定正文起点。
圆圈数字正文从 `+1` 开始，编号列表要跳过整个 `1. `，混用会切出「. 用反常识…」这种残渣。

### 下载加速（比特彗星那套能用上的部分）

BitComet 的核心是「多连接分片 + 断点续传」，这部分对普通 HTTP 下载完全适用，而且效果显著：

| | 单连接 | 8 连接 | 16 连接 |
|---|---|---|---|
| hf-mirror 实测 | 247 KB/s | ~950 KB/s | 1.5~1.9 MB/s |

`downloader.fetchToFile` 就是这套：先 `Range: bytes=0-0` 探测大小和是否支持分段，
再按「扩容到最大线程时每线程仍有 4 块可抢」反推块大小，6 条连接起步，
5 秒测一次均速，低于 6 MB/s 就扩到 12、16 条。每块失败重试 3 次并回退进度。

**模型下载原本没走这条路**——`asr.downloadModel` 自己写了个单流 `fetch`，
所以 32MB 的模型要几分钟。改成调用 `fetchToFile` 后：18 秒，均速 1.6 MB/s。

**速度估计必须用滑动窗口**。原来用「累计字节 / 累计耗时」，多线程刚建连的头几秒
严重低估，界面显示「10.8 KB/s · 剩 48 分」，实际 20 秒就完了。
改成最近 5 秒窗口，并且样本不足 2.5 秒不显示 ETA。

**用不上的部分**：长效种子、ED2K、P2P 加速 HTTP——这些依赖 BitComet 自己的
私有网络和索引服务。而且我们的直链是带签名的临时 URL，只有当前会话能用，
不存在别的 peer 持有同一份数据，P2P 加速无从谈起。

### HLS（m3u8）流

`yt-dlp` 对不少站点（AcFun 等）只给 `m3u8_native` 格式。这类地址**不能当文件处理**：

- `<video>` 不认 HLS，直接塞 `stream://` 会一直转圈（「视频加载不出来」就是这么来的）
- Range 下载只能拿到几 KB 的播放列表，存成 .mp4 是坏的

所以 `ytdlp.resolve()` 会带 `hls: true` 标记，走两条独立的路：

| 场景 | 做法 |
|---|---|
| 预览 | `media:remux` 用 ffmpeg `-c copy` 转成本地 mp4 缓存到 temp，再交给 `<video>`；同一 URL 只转一次 |
| 下载 | `url:download` 里用 ffmpeg 边拉分片边封装，`-progress` 的 `out_time_us` 对总时长算百分比 |

两个细节：

- **不要加 `-bsf:a aac_adtstoasc`**：TS 源 ffmpeg 会自动插入，fMP4 源加了反而报错。
- **`-reconnect*` 只对 http(s) 有效**，本地文件加上会直接 `Option reconnect not found` 退出。

### 原生控件的深色问题

`<select>` 的下拉列表是**系统窗口**，不是 DOM——CSS 管不到它，CDP 截图也截不到。
系统是浅色主题时，深色界面里会突然弹出一块白，非常突兀。

两处一起改才压得住：

1. 主进程 `nativeTheme.themeSource = 'dark'`（放在 `app.whenReady()` 里，窗口创建之前）；
2. `select option { background:#121216; color:var(--text) }` 兜底。

只加 CSS 不行，因为弹层由系统绘制；只设 `nativeTheme` 也行，但 `option` 的选中态还是系统蓝，
不如自己染成铜色协调。

验证方式：用 `Input.dispatchMouseEvent` 真实点击 select（JS 的 `.click()` 不会弹原生层），
再用 .NET 的 `Graphics.CopyFromScreen` 截全屏——CDP 截图拿不到这个弹层。

### 输出位置

默认写到源文件同目录，文件名加后缀（如 `_audio`、`_compressed`、`_clip`）。点「更改」可指定固定输出目录。

**链接提取的视频**和**文案提取的字幕**各自记一个保存目录：设一次就变默认，下次直接落地不再弹框，随时还能点「更改」换掉。两个目录互不影响。

### 任务队列
底部面板显示进度、速度与结果。完成后可「打开位置」直接定位到产物；失败时点「详情」查看 ffmpeg 的完整报错。

---

## 开发与自检

```bash
npm start                                  # 开发模式启动
npm start -- "file.mp4" --tool=extract-audio   # 指定文件与工具
```

内置几个调试开关，便于批量验证与自动化冒烟测试：

| 参数 | 作用 |
|---|---|
| `--tool=<id>` | 启动后直接切到指定工具 |
| `--url=<链接>` | 预填链接并切到「链接提取」 |
| `--out=<路径>` | 配合 `--url`，跳过保存对话框直接写入指定路径 |
| `--autorun` | 载入后自动执行当前工具一次 |
| `--shot=<path>` | 截图窗口后退出（配合上两者做回归验证） |
| `--shotdelay=<ms>` | 截图前的等待时长，下载类测试需要调大 |

例：跑一次完整链路并留存截图

```bash
npx electron . "test.mp4" --tool=extract-audio --autorun --shot=out.png
```

命令行直接下载一个链接：

```bash
npx electron . --url="https://www.bilibili.com/video/BVxxxx" --out="D:\a.mp4" --autorun
```

### 目录结构

```
E:\视频提取\            仓库根（源码 + 成品）
├── main.js              主进程：ffmpeg 调度、媒体探测、进度回传、本地流协议、解析链路
├── resolver.js          链接解析：短链展开、抖音 / B站 / 通用页面（纯 HTTP）
├── ytdlp.js             yt-dlp 后端：-J 拿元数据、挑单文件流、统一返回结构
├── browser-resolver.js  页面内实时截流：隐藏窗口加载页面，网络层截媒体地址
├── downloader.js        下载器：Range 分段并发（6 连接）
├── asr.js               文案提取：找 Python、抽音轨、跑 whisper、解析进度与字幕格式
├── workbench.js         内容工作台：state.json 读写、Markdown 镜像、提示词、统计
├── asr_worker.py        whisper 子进程（逐段打印，父进程据此算进度）
├── preload.js           contextBridge 安全桥（含 emerge* 采集桥与 emergeAi* 浏览桥）
├── emerge.js            侧车门面（Facade）：只组合 supervisor + api，保留 19 个业务方法与 restartIfIdle/stop，不直接 spawn/发 HTTP
├── src/
│   ├── bridge/
│   │   ├── emerge-process.js   进程监督者 SidecarProcess：定位目录、随机 loopback 端口拉起、健康检查、防双开等待、taskkill 进程树清理
│   │   ├── emerge-client.js    HTTP 契约 EmergeApiClient：19 个方法的路径/参数/超时、错误状态透传、shotUrl/screenshot/url 绝对化、saveScreenshot
│   │   └── emerge-env.js       纯函数环境契约 buildSidecarEnv 与 resolveSidecarDir（VISION_ENV_MAP、HOST_LLM_KEYS 清理、MUTE_AUDIO、并发夹取、CHROME_PATH 透传）
│   └── config/
│       └── normalize.js        纯函数配置归一化（normAgent / normDownload / normPreview / normVision / downloadOptsFromConfig，无 Electron/fs 依赖）
├── test/unit/           Node 内置 test 单测、架构断言、契约快照与实时侧车契约测试（npm test 自动先跑 verify:emerge）
├── emerge-browser/      采集侧车同步镜像（不进库、禁止直接改；源在 E:\涌现\项目\涌现浏览器，_pkg/sync-emerge.js 生成）
├── assets/              运行时图标（窗口/任务栏）
├── bin/                 随包二进制（不进 asar，走 extraResource）
│   ├── ffmpeg.exe       ffmpeg 6.1.1 essentials（static）
│   ├── ffprobe.exe
│   ├── yt-dlp.exe       yt-dlp 2026.12.06（1754 个 extractor）
│   └── whisper/         whisper-cli.exe + whisper.dll + ggml*.dll
├── models/              语音模型 ggml-*.bin（不进 asar）
├── build/               图标与音效生成脚本（目录不进 asar，但 assets 产物进 asar）
│   ├── icon.svg         图标设计稿（改这里）
│   ├── make-icon.js     SVG → 多尺寸 PNG
│   ├── make-ico.py      PNG → icon.ico
│   ├── make-sounds.py   原创提示音合成脚本（生成 4 个 WAV 到 assets/sounds/）
│   └── icon.ico         打包用图标
├── assets/              随 asar 打包的静态资源（窗口图标 + sounds/*.wav 完成提示音）
├── renderer/
│   ├── index.html       界面骨架（含右上角 #egoSwitchBtn 与左下大号设置按钮；按序引入各渲染脚本）
│   ├── styles.css       深色主题（含 .set-* 统一设置、.ai-* 工作台、.ai-win-* 窗口现场、.ego-* 切换器、提示卡片样式）
│   ├── app.js           工具定义（25 个 TOOLS）、FFmpeg 命令构建、工具页分派与默认首页逻辑
│   ├── settings.js      统一设置弹窗（7 页签：通用 / Agent 与提示音 / AI 模型 / 链接解析 / 下载与预览 / 内置浏览器与视觉 / 环境与路径）
│   ├── ai.js            AI 工作台（Spaces 总览 / 新建任务 / 任务现场 / 轮询调度与视图分派）
│   ├── ai-space.js      窗口现场视图 view='space'（窗口标签条、实时画面输入转发、接管/交还/我的窗口）
│   ├── agent-hub.js     全局 Agent 中枢（顶部 ego(lite) 切换面板、后台任务胶囊、完成通知卡、完成提示音播放与去重）
│   └── i18n.js          中英文切换字典、动态正则与 MutationObserver
├── 启动.bat
├── package.json
├── _pkg/                打包与守卫脚本（pack.js / sync-emerge.js / verify-emerge.js / make-zip.py / installer.nsi）
├── _test/               自检脚本与截图（不进安装包）
├── FrameGlean/     打包成品（不进版本库）
├── 使用说明.txt
└── 图标.png
```

工具全部定义在 `renderer/app.js` 的 `TOOLS` 数组里，每个工具只需声明字段与 `build()` 返回的 ffmpeg 参数，新增一个功能通常不超过 30 行。

### 侧车桥分层与契约护栏（v2.2.1）

1. **依赖方向**：`main.js` → `emerge.js`（门面）→ `src/bridge/emerge-process.js`（进程监督）与 `src/bridge/emerge-client.js`（HTTP 契约）；
   `emerge-process.js` → `emerge-env.js`（纯环境映射）；`main.js` 与 `emerge-env`/`contracts` 测试 → `src/config/normalize.js`（纯配置规则）。
   - `emerge-client.js` 禁止 `child_process` / Electron / `emerge-process`；`emerge-process.js` 不理解 `/api/runs`、`/api/spaces` 等业务路径、不依赖 Electron；`emerge.js` 不直接 `require('child_process')` / `net` / `electron`。以上由 `test/unit/architecture.test.js` 静态断言守住。
   - 跨进程边界不变：宿主不 import 侧车源码，只通过 `ELECTRON_RUN_AS_NODE=1` 拉起 `emerge-browser/src/index.mjs serve`（绑定 `127.0.0.1` 随机端口），经 loopback HTTP + 环境变量交互；`preload.js` 的 19 个 `emerge:*` IPC 与 `window.api` 键集合保持不变。
2. **配置归一化与视觉/静音契约**：
   - `config:set` 对 `download` / `preview` / `vision` / `agent` 做「先合并 prev 再 `norm*`」；`normVision` 字段集合与 `emerge-env.js` 的 `VISION_ENV_MAP` 键集合**严格一一对应**（含 `extraArgs`、`cacheType`、`threads`），防止往返丢字段。
   - `MUTE_AUDIO` 默认 `'1'`；侧车 `config.muteAudio`（默认 `true`）控制 Chromium 与采集 `--mute-audio` 启动参数。后台并行数 `MAX_CONCURRENT_RUNS` 为 1–6 的整数字符串。`CHROME_PATH` 只在 `agent.chromePath` 非空时透传。
3. **镜像与打包守卫**：
   - 源仓 `E:\涌现\项目\涌现浏览器`（可用 `EMERGE_SRC` 指定）→ `node _pkg/sync-emerge.js` → 镜像 `emerge-browser/`（同步 `src/`、`public/`、`package*.json`、`.env` 与 `node_modules/playwright-core`，清理 `src`/`public` 陈旧文件与空目录，结束后 SHA-256 全量核对）。
   - `npm test` 的 `pretest` 与 `npm run dist`（`pack.js`）都会先校验/同步镜像一致性；`verifyEmerge` 报 `missing` / `mismatched` / `extra` 时拒绝通过。
   - 打包产物里的 `resources/emerge-browser/.env` 由 `pack.js` 的 `sanitizePackagedVisionEnv` 移除 `VISION_LLAMA_SERVER` / `VISION_MODEL_PATH` / `VISION_MMPROJ_PATH` 三个打包机路径键（开发镜像 `.env` 不动）。换机用户在「设置 → 内置浏览器与视觉」填写后写入 `config.json` 的 `vision` 段，经 `buildSidecarEnv` 注入的环境变量优先级高于侧车 `.env`（`loadDotEnv` 不覆盖已存在 env）。
   - 侧车 `loadDotEnv` 只加载 `.env` 中宿主未显式设置的环境变量：因此若 `config.json` 未配置 `vision`（`getVision` 返回 `{}`），开发运行会回退读取镜像 `.env` 的 `VISION_*`（含本机视觉模型路径）；测试若要禁止模型自启，应在测试 `config.json` 的 `vision` 或 `buildSidecarEnv` 入参中显式传 `autostart: false`（输出 `VISION_AUTOSTART='false'`）。
4. **测试与宿主 E2E**：
   - `npm test`：`test/unit/` 下的架构、归一化、桥客户端、环境契约、门面/IPC/`window.api` 快照、镜像守卫与 `pack.js` `.env` 清洗测试，以及 `sidecar-live-contract.test.js`（真实拉起镜像侧车子进程，用离线 `demo` 策略和临时 HTTP 夹具验证全部响应信封、400/404 透传、截图落盘与 `stop()` 进程退出；全程随机 loopback 端口、`vision.autostart=false`）。
   - 侧车宿主联动脚本位于 `E:\涌现\项目\涌现浏览器\test-host\`（`npm run test:frameglean`、`test:frameglean-login`、`test:frameglean-ai`、`test:frameglean-ai-err`、`test:agent-e2e`）。这些脚本均用 `FRAMEGLEAN_USER_DATA` 隔离用户数据：
     - 跑截图类脚本建议设 `FG_SHOTS=<临时目录>`（否则 `ai-ui` / `ai-err` / `agent-e2e` 默认覆盖侧车 `docs/assets/` 下截图）。
     - 测打包/绿色版可执行文件：设 `FG_EXE=<FrameGlean.exe 绝对路径>`、`FG_PACKAGED=1`（`ai-ui` / `ai-err` / `agent-e2e` 支持 `FG_EXE` 直接指定任意 exe，包括 `dist\FrameGlean-win32-x64\FrameGlean.exe`）；采集集成脚本 `test:frameglean` 用 `FRAMEGLEAN_EXE=<exe>` + `FRAMEGLEAN_CWD=<exe目录>` + `FRAMEGLEAN_TEST_PACKAGED=1`。
     - `test:frameglean` 与 `test:frameglean-login` 会加载侧车 `.env` 的本地视觉模型配置（启动本机 llama-server），并在断言中验证关闭宿主后 `127.0.0.1:8081` 的 llama-server 随之退出。



### 图标

```bash
npm run icon      # icon.svg → 多尺寸 PNG → icon.ico
```

`make-icon.js` 用 Electron 自带的 Chromium 渲染 SVG（保证渐变/滤镜和设计稿一致），
`make-ico.py` 负责封 ICO。**小尺寸必须是 DIB 格式**——Windows 只对 256×256 这一档支持
PNG 压缩的 RT_ICON，16~128 塞 PNG 会让资源管理器/任务栏回退成通用 exe 图标。

### 打包

```bash
npm run dist      # 产出 dist/FrameGlean-win32-x64/
```

用 `@electron/packager`，`--asar` 打成一个包、`prune` 剔掉 devDependencies。
排除 `_test` / `build` / `dist` / `emerge-browser`（侧车另走 extraResource）。

`bin/` 和 `models/` 走 `extraResource` 落到 `resources/` 下，**不能进 asar**——
`whisper-cli.exe` / `ffmpeg.exe` 是外部进程，读不到 asar 里的文件。

正式打包脚本在 `_pkg/pack.js`（`npm run dist` 的等价物，但带 `extraResource` 与版本信息）：

```bash
cd _pkg && node pack.js
```

打包后才会暴露的四个坑：

0. **内置采集侧车**：`_pkg/pack.js` 打包前先跑 `_pkg/sync-emerge.js`，把源项目复制到 `emerge-browser/` 并作为 `extraResource` 落到 `resources/emerge-browser/`；同步脚本可用 `EMERGE_SRC` 覆盖源目录，缺少 `node_modules/playwright-core` 会报错。本地视觉模型不随包，路径在 `resources/emerge-browser/.env`（`VISION_*`）或 `config.json` 的 `vision`，未配置时采集退回 DOM 抽取。
1. **asar 里的文件外部进程读不到**。`asr_worker.py` 要交给 python 执行，
   打包后 `__dirname` 指向 `app.asar` 内部，python 打不开 —— `asr.js` 里的
   `resolveWorker()` 会先把它复制到 `%TEMP%\videoextract-asr\` 再执行。
2. **`ELECTRON_RUN_AS_NODE`**。如果宿主环境残留这个变量，打包出来的 exe 会退化成
   纯 Node，报 `bad option: --xxx`。双击启动不受影响，命令行验证时记得清掉。
3. **whisper.cpp 只认窄字符路径**。路径里带中文（比如装在 `E:\视频提取\`）时，
   `whisper-cli.exe` 会直接 `abort`，退出码 `0xC0000409`，连错误都不打。
   `asr.js` 的 `toAsciiPath()` 会先把模型/音频/输出中转到一个纯 ASCII 临时目录
   （同盘用硬链接，跨盘才复制），跑完清理。
4. **`@electron/get` 直连 github 会 ECONNRESET**。用 `ELECTRON_ZIP_DIR` 指到本地缓存的
   `electron-v<ver>-win32-x64.zip` 所在目录，避免每次重新下载。

---

## 已知限制

- **仅支持 Windows**：`drawtext` 的字体路径写死为 `C:\Windows\Fonts\msyh.ttc`，其他平台需改 `app.js` 中 `text` 工具的 `font` 变量。
- **未做硬件加速**：全部走 CPU 编码。4K 长视频压缩会较慢，可在 `compress` 的 `build()` 里加 `-hwaccel` 或换 `h264_nvenc`。
- **去水印为插值算法**：不是 AI 修复，效果受背景复杂度影响。
- **进度依赖总时长**：对无法解析时长的文件，进度条会停在 0%，但任务仍会正常完成。
- **页面截流需要一次页面加载**：抖音链接解析要 4~6 秒，比纯 HTTP 慢；这是让页面自己算签名的代价。
- **页面截流拿到的是网页画质**：如 1024×576，不是原片。要原片得走解析服务。
- **文案提取是 CPU 推理**：`small` 模型大约 1 分钟音频耗时 5~9 秒；长视频建议先用「剪辑片段」切出需要的段落。`tiny` 更快但错字明显。
- **文案提取不做说话人分离**：单人或混音素材都能转，但不会标 `[说话人N]`。
- **安装包**：NSIS 安装包见 `_pkg/installer.nsi`（产出 `FrameGlean-<ver>-windows-amd64-setup.exe`，支持应用内自动更新）；快捷方式文件名自 2026-12-27 起为 `FrameGlean.lnk`（桌面/开始菜单），开始菜单文件夹与应用显示名仍为「拾帧 FrameGlean」。
- **内置浏览器采集依赖本机环境**：需要系统 Chrome 或 Edge（侧车用 `playwright-core` 驱动，不随包浏览器）；本地视觉模型与 llama-server 路径需按本机修改 `resources/emerge-browser/.env` 或「设置 → 内置浏览器与视觉」，否则只做 DOM 抽取。
- **AI 浏览默认无窗口（headless）**：遇到 `handoff` 可在界面补充说明后点继续；纯滑块拖动/扫码等必须在浏览器窗口里人工操作的验证在无头模式下无法直接代操作（登录态可由爆款库采集的持久化 Profile 流程处理）。真实模型需自行在「设置 → AI 模型」配置兼容 `tools` 的 OpenAI 兼容接口；未配置时用离线演示策略。侧车自带 Docker 部署文件，但本机未安装 Docker，镜像未在本机构建验证。
- **AI 自动化测试**：侧车仓库内 `npm run test:spaces`（空间输入转发与严格配对接管/交还 HTTP E2E）、`npm run test:agent-e2e`（Agent 优先首页 / `ego(lite)` 切换器 / 提示音选择与只响一声 / 后台并行不抢界面 / 接管人工输入续跑全流程 E2E）、`npm run test:frameglean-ai`（设置页签 + 保存目录 + 英文残留 + 离线演示全流程）与 `npm run test:frameglean-ai-err`（模型不可达 → 失败横幅与错误步骤）。FrameGlean UI 测试加 `FG_PACKAGED=1` 默认测安装版，`FG_EXE=<路径>` 指定绿色版 exe。测试通过 `FRAMEGLEAN_USER_DATA` 隔离配置，不污染真实用户数据。
- **侧车副本同步坑**：开发版 FrameGlean 默认加载 `E:\视频提取\emerge-browser`（`sync-emerge.js` 同步副本），改了侧车源码后**必须先跑 `node _pkg/sync-emerge.js`**（或跑 `pack.js`）再跑开发版 FrameGlean，否则开发版仍在用旧侧车逻辑。


---

## Android 架构与测试（v2.4.0）

- **工程与许可**：`android/`（Kotlin + Jetpack Compose Material3，包名 `com.luofu125.frameglean`，minSdk 26 / targetSdk 35，ffmpeg-kit 16KB full-gpl + whisper.cpp JNI `libframeglean_asr.so`），包名内所有代码均为本仓自研（未合入旧 originax 包代码），随仓库以 GPL-3.0 + 署名发布。
- **分层边界**（沿用桌面「纯规则不碰 UI/IO，传输与用例解耦」原则）：
  - **纯领域/纯函数层**（可直接在 JVM 单测）：`MediaPlan`（ffmpeg 参数与命名）、`AppSettings.kt` 中的 `normDownloadSettings` / `PreviewChannels` / `cleanAiKey`、`AiClient.parseFive` / `extractBalanced`、`LinkResolver.parseGenericHtml` / `parseCustomBody` / `percentDecode`、`HorizonRadar` 的 XML（SAX 防 XXE）/ JSON / HTML 解析、`dedupe` / `interleave` 与简报拼装、`PreviewSyncPolicy`、`AgentRunner`（循环、状态机、JSON 动作解析、安全 URL 拦截与历史裁剪，`PageDriver` 和 `LlmCaller` 均通过接口注入）、`Updates.pickBestApkRelease` / `parseSha256FromSums`。
  - **传输与平台适配层**：`LinkTransport`（默认 `OkHttpLinkTransport`，测试可注入假实现）、`Transfer`（OkHttp Range 分片并发 + FileChannel 位置写 + 3 次重试与扩容）、`Engine`（ffmpeg-kit 封装含 `remuxHls`）、`WebViewPageDriver`（主线程 `evaluateJavascript` 驱动 WebView、原生 value setter 输入兼容前端框架、绘制 JPEG 截图）、`Updates`（GitHub API 查询与 `SHA256SUMS` 校验下载、`FileProvider` 安装意图）。
  - **存储与界面层**：`AppSettings`（普通设置存 `app_settings`，AI Key 单独存 `ai_local_only`，清单 `allowBackup="false"` 防云备份外泄）、`Workbench`（`state.json` + Markdown 单向镜像，与桌面结构一致）、`RadarStore`（`filesDir/radar/yyyy-MM-dd.md`）。Compose 界面为 `FrameGleanApp`（抽屉 + NavHost，首页 `HomeScreen` 固定 4 页签），新页面 `AgentScreen`（会话挂在 `MainViewModel.agent` 跨页存活）、`RadarScreen`、`SettingsScreen`（各设置分区也可内嵌复用）。
- **单元测试**：统一用 `source E://涌现//工具//frameglean-android//env.sh` 后的 `fgtest` 执行（当前 **76 个**）。测试全部离线可重复：HTTP 测试用 `MockWebServer`，平台存储用 Robolectric `SharedPreferences`。
  - `HorizonRadarTest.live_four_source_fetch_smoke_when_enabled` 默认直接返回（不依赖外网稳定性）；要跑真实四源联网验证可执行 `FG_LIVE_NET=1 fgtest --tests "*HorizonRadarTest.live_four_source_fetch_smoke_when_enabled"`。
- **构建与签名**：`fgbuild assembleRelease` 输出 `app/build/outputs/apk/release/app-release.apk`；keystore 与 `keystore.properties` 只在本地（已 `.gitignore`），不得入库。当前 v2.4.0 与已发布 v2.3.0 使用同一证书（SHA-256 指纹前缀 `fedf2d79`），支持覆盖安装。
