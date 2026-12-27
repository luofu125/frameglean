'use strict';

/* 打包成 Windows 应用：排除测试与构建目录，写入版本信息
 * 版本号以根目录 package.json 的 version 为唯一来源（也支持环境变量 PACK_APP_VERSION 覆盖），避免多处写死漂移。
 * 作为模块 require 时不执行打包/同步副作用，仅导出函数供单测调用。 */

const { packager } = require('@electron/packager');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const ROOT = path.resolve(__dirname, '..');
const OUT = path.join(ROOT, 'dist');
const APP_VERSION = process.env.PACK_APP_VERSION || require('../package.json').version;
const { syncEmerge, verifyEmerge, DEST: EMERGE_DIR } = require('./sync-emerge');

/* 默认只带一个小模型（修改意见 B1）：small 及以上留给 asr.downloadModel 首次使用时在线下载。
 * 可用 PACK_MODEL 指定文件名（默认 ggml-base-q5_1.bin，约 60MB）。找不到时退回原 models/ 目录。 */
const MODEL_FILE = process.env.PACK_MODEL || 'ggml-base-q5_1.bin';
function stageModels() {
  const src = path.join(ROOT, 'models');
  const hit = path.join(src, MODEL_FILE);
  if (!fs.existsSync(hit)) {
    console.warn('[models] 没找到', MODEL_FILE, '→ 原样打包 models/ 目录');
    return src;
  }
  // 目录的 basename 必须叫 models，extraResource 才会放到 resources/models
  const stage = path.join(os.tmpdir(), 'ves-models-stage', 'models');
  fs.rmSync(path.dirname(stage), { recursive: true, force: true });
  fs.mkdirSync(stage, { recursive: true });
  fs.copyFileSync(hit, path.join(stage, MODEL_FILE));
  console.log('[models] 只带', MODEL_FILE);
  return stage;
}

// 打包后清洗内置侧车 .env：剔除打包机的本机绝对路径，避免换机后指向不存在的 E:\涌现 / E:\LocalAI。
// 开发版同步目录的 .env 不受影响；换机由用户在「设置 → 内置浏览器与视觉」配置（config.json 的 vision 段，优先级高于 .env）。
function sanitizePackagedVisionEnv(appDir) {
  const envPath = path.join(appDir, 'resources', 'emerge-browser', '.env');
  if (!fs.existsSync(envPath)) return;
  const DROP_KEYS = new Set(['VISION_LLAMA_SERVER', 'VISION_MODEL_PATH', 'VISION_MMPROJ_PATH']);
  const kept = [];
  for (const line of fs.readFileSync(envPath, 'utf8').split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const eq = trimmed.indexOf('=');
    const key = eq > 0 ? trimmed.slice(0, eq).trim() : '';
    if (DROP_KEYS.has(key)) continue;
    kept.push(trimmed);
  }
  const header = [
    '# 内置浏览器侧车通用配置（已由 pack.js 去除打包机本机绝对路径）',
    '# 视觉模型路径请在 FrameGlean「设置 → 内置浏览器与视觉」中填写（config.json 的 vision 段，优先级高于本文件）。',
  ].join('\r\n');
  fs.writeFileSync(envPath, header + '\r\n' + kept.join('\r\n') + '\r\n', 'utf8');
  console.log('[emerge] 已清洗安装包侧车 .env 本机路径 ->', envPath);
}

async function main() {
  syncEmerge();
  const mirror = verifyEmerge();
  if (!mirror.ok) throw new Error('打包前镜像校验失败：' + JSON.stringify(mirror));

  const MODELS_DIR = stageModels();
  try {
    const paths = await packager({
      dir: ROOT,
      name: 'FrameGlean',
      platform: 'win32',
      arch: 'x64',
      icon: path.join(ROOT, 'build', 'icon.ico'),
      out: OUT,
      overwrite: true,
      asar: true,
      prune: true,
      appVersion: APP_VERSION,
      // 直连 github 会 ECONNRESET，直接喂本地缓存的 electron zip
      electronZipDir: process.env.ELECTRON_ZIP_DIR || undefined,
      appCopyright: '小拙',
      // bin/ 与 models/ 必须放在 asar 外面：whisper-cli、ffmpeg 是外部进程，读不到 asar
      extraResource: [
        path.join(ROOT, 'bin'),
        MODELS_DIR,
        EMERGE_DIR,
      ],
      ignore: [
        /[\\/]android([\\/]|$)/,
        /[\\/]_test([\\/]|$)/,
        /[\\/]_pkg([\\/]|$)/,
        /[\\/]_tmp([\\/]|$)/,
        /[\\/]test([\\/]|$)/,
        /[\\/]snapshots([\\/]|$)/,
        /[\\/]docs([\\/]|$)/,
        /[\\/]CHANGELOG\.md$/,
        /[\\/]LICENSE$/,
        /[\\/]build([\\/]|$)/,
        /[\\/]dist([\\/]|$)/,
        /[\\/]\.workbuddy-ai([\\/]|$)/,
        /[\\/]\.git([\\/]|$)/,
        /[\\/]bin([\\/]|$)/,
        /[\\/]models([\\/]|$)/,
        /[\\/]emerge-browser([\\/]|$)/,
        // 成品目录、快捷方式与打包输出目录，不进安装包
        /[\\/]视频提取 Studio[^\\/]*([\\/]|$)/,
        /[\\/]FrameGlean[^\\/]*([\\/]|$)/,
        /[\\/]使用说明\.txt$/,
        /[\\/]图标\.png$/,
      ],
      win32metadata: {
        CompanyName: '小拙',
        FileDescription: '拾帧 FrameGlean',
        ProductName: '拾帧 FrameGlean',
        InternalName: 'frameglean',
        OriginalFilename: 'FrameGlean.exe',
        LegalCopyright: '小拙',
      },
    });

    // 裁掉用不到的 Chromium 语言包：55 个 48.8MB → 只留 4 个 2.3MB（修改意见 B2）
    const keepLocales = new Set(['zh-CN.pak', 'zh-TW.pak', 'en-US.pak', 'en-GB.pak']);
    for (const appDir of paths) {
      const locDir = path.join(appDir, 'locales');
      try {
        for (const f of fs.readdirSync(locDir)) {
          if (!keepLocales.has(f)) fs.rmSync(path.join(locDir, f), { force: true });
        }
        console.log('locales pruned ->', locDir);
      } catch (e) {
        console.warn('locales prune skipped:', e.message);
      }
      sanitizePackagedVisionEnv(appDir);
    }
    console.log('OK ->', paths.join('\n'));
    return paths;
  } finally {
    try { fs.rmSync(path.join(os.tmpdir(), 'ves-models-stage'), { recursive: true, force: true }); } catch (_) {}
  }
}

module.exports = { main, sanitizePackagedVisionEnv, APP_VERSION, MODEL_FILE };

if (require.main === module) {
  main().catch((e) => {
    console.error('FAIL', e);
    process.exit(1);
  });
}
