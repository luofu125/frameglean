'use strict';

/* 把 涌现浏览器（内置采集侧车）同步到 FrameGlean 仓库的 emerge-browser/，供开发运行与打包 extraResource。 */
const fs = require('node:fs');
const path = require('node:path');

const DEST = path.join(__dirname, '..', 'emerge-browser');
const CANDIDATES = [
  process.env.EMERGE_SRC,
  'E:/涌现/项目/涌现浏览器',
].filter(Boolean);

function findSrc() {
  for (const d of CANDIDATES) {
    if (d && fs.existsSync(path.join(d, 'src', 'index.mjs'))) return d;
  }
  throw new Error('找不到 涌现浏览器 源码目录（可设 EMERGE_SRC）');
}

function copyDir(src, dest, skip = new Set()) {
  fs.mkdirSync(dest, { recursive: true });
  for (const ent of fs.readdirSync(src, { withFileTypes: true })) {
    if (skip.has(ent.name)) continue;
    const s = path.join(src, ent.name);
    const d = path.join(dest, ent.name);
    if (ent.isDirectory()) copyDir(s, d, skip);
    else if (ent.isFile()) fs.copyFileSync(s, d);
  }
}

function syncEmerge() {
  const SRC = findSrc();
  // 不整目录删除（避免触发批量删除保护/杀软误报）：直接覆盖同步
  fs.mkdirSync(DEST, { recursive: true });
  for (const f of ['package.json', 'package-lock.json', '.env', '.env.example']) {
    const s = path.join(SRC, f);
    if (fs.existsSync(s)) fs.copyFileSync(s, path.join(DEST, f));
  }
  copyDir(path.join(SRC, 'src'), path.join(DEST, 'src'));
  copyDir(path.join(SRC, 'public'), path.join(DEST, 'public'));
  // 只带运行依赖 playwright-core
  const nm = path.join(DEST, 'node_modules');
  fs.mkdirSync(nm, { recursive: true });
  const pw = path.join(SRC, 'node_modules', 'playwright-core');
  if (!fs.existsSync(pw)) throw new Error('缺少 node_modules/playwright-core，请先在 涌现浏览器 目录 npm install');
  copyDir(pw, path.join(nm, 'playwright-core'));
  console.log('[sync-emerge] 已同步到', DEST);
  return DEST;
}

module.exports = { syncEmerge, DEST };

if (require.main === module) syncEmerge();
