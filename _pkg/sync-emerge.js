'use strict';

/* 把 涌现浏览器（内置采集侧车）同步到 FrameGlean 仓库的 emerge-browser/，供开发运行与打包 extraResource。
 * 约定：
 *   - emerge-browser/ 是纯生成镜像，禁止直接改其中的 src/ 与 public/；
 *   - 同步不仅覆盖新文件，还会清理镜像 src/、public/ 中源仓已删除的陈旧文件，并在结束时做 SHA-256 全量核对；
 *   - verifyEmerge() 不修改文件，供 pretest / 打包前守卫调用。 */

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const ROOT = path.resolve(__dirname, '..');
const DEST = path.join(ROOT, 'emerge-browser');
const CANDIDATES = [
  process.env.EMERGE_SRC,
  'E:/涌现/项目/涌现浏览器',
].filter(Boolean);

const TOP_FILES = ['package.json', 'package-lock.json', '.env', '.env.example'];
const CODE_DIRS = ['src', 'public'];
const PW_PKG = path.join('node_modules', 'playwright-core', 'package.json');

function findSrc() {
  for (const d of CANDIDATES) {
    if (d && fs.existsSync(path.join(d, 'src', 'index.mjs'))) return d;
  }
  throw new Error('找不到 涌现浏览器 源码目录（可设 EMERGE_SRC）');
}

function sha256(file) {
  return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}

// 返回以 / 分隔的相对路径（跨平台稳定，便于报告与快照）
function walkRel(dir) {
  const out = [];
  if (!fs.existsSync(dir)) return out;
  const walk = (cur, rel) => {
    for (const ent of fs.readdirSync(cur, { withFileTypes: true })) {
      const r = rel ? rel + '/' + ent.name : ent.name;
      const full = path.join(cur, ent.name);
      if (ent.isDirectory()) walk(full, r);
      else if (ent.isFile()) out.push(r);
    }
  };
  walk(dir, '');
  return out.sort();
}

const toFsRel = (rel) => rel.split('/').join(path.sep);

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

// 只清理镜像的代码目录（src/public）内源仓已不存在的文件，并自底向上移除空目录
function pruneStaleDir(srcDir, destDir) {
  if (!fs.existsSync(destDir)) return;
  for (const rel of walkRel(destDir)) {
    if (!fs.existsSync(path.join(srcDir, toFsRel(rel)))) {
      fs.rmSync(path.join(destDir, toFsRel(rel)), { force: true });
    }
  }
  const dirs = [];
  const collectDirs = (cur) => {
    for (const ent of fs.readdirSync(cur, { withFileTypes: true })) {
      if (!ent.isDirectory()) continue;
      const full = path.join(cur, ent.name);
      collectDirs(full);
      dirs.push(full);
    }
  };
  collectDirs(destDir);
  for (const d of dirs) {
    try { if (fs.readdirSync(d).length === 0) fs.rmdirSync(d); } catch (_) {}
  }
}

function verifyEmerge({ srcDir, destDir = DEST } = {}) {
  const SRC = srcDir || findSrc();
  const missing = [];
  const mismatched = [];
  const extra = [];
  const expected = new Set();

  for (const dir of CODE_DIRS) {
    for (const rel of walkRel(path.join(SRC, dir))) expected.add(dir + '/' + rel);
  }
  for (const f of TOP_FILES) {
    if (fs.existsSync(path.join(SRC, f))) expected.add(f);
  }
  expected.add('node_modules/playwright-core/package.json');

  for (const rel of expected) {
    const s = path.join(SRC, toFsRel(rel));
    const d = path.join(destDir, toFsRel(rel));
    if (!fs.existsSync(s)) { missing.push(rel + '（源仓缺失）'); continue; }
    if (!fs.existsSync(d)) { missing.push(rel); continue; }
    if (sha256(s) !== sha256(d)) mismatched.push(rel);
  }

  for (const dir of CODE_DIRS) {
    for (const rel of walkRel(path.join(destDir, dir))) {
      if (!expected.has(dir + '/' + rel)) extra.push(dir + '/' + rel);
    }
  }

  return {
    ok: missing.length === 0 && mismatched.length === 0 && extra.length === 0,
    checked: expected.size,
    missing: missing.sort(),
    mismatched: mismatched.sort(),
    extra: extra.sort(),
  };
}

function syncEmerge({ srcDir, destDir = DEST } = {}) {
  const SRC = srcDir || findSrc();
  // 不整目录删除（避免触发批量删除保护/杀软误报）：直接覆盖同步 + 精准清理镜像代码目录陈旧文件
  fs.mkdirSync(destDir, { recursive: true });
  for (const f of TOP_FILES) {
    const s = path.join(SRC, f);
    if (fs.existsSync(s)) fs.copyFileSync(s, path.join(destDir, f));
  }
  for (const dir of CODE_DIRS) {
    copyDir(path.join(SRC, dir), path.join(destDir, dir));
    pruneStaleDir(path.join(SRC, dir), path.join(destDir, dir));
  }
  // 只带运行依赖 playwright-core
  const pw = path.join(SRC, 'node_modules', 'playwright-core');
  if (!fs.existsSync(pw)) throw new Error('缺少 node_modules/playwright-core，请先在 涌现浏览器 目录 npm install');
  copyDir(pw, path.join(destDir, 'node_modules', 'playwright-core'));

  const res = verifyEmerge({ srcDir: SRC, destDir });
  if (!res.ok) {
    throw new Error('[sync-emerge] 同步后哈希校验失败：' + JSON.stringify({ missing: res.missing, mismatched: res.mismatched, extra: res.extra }));
  }
  console.log(`[sync-emerge] 已同步并校验 ${res.checked} 项一致 ->`, destDir);
  return destDir;
}

module.exports = { syncEmerge, verifyEmerge, findSrc, DEST, ROOT };

if (require.main === module) syncEmerge();
