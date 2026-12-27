'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { syncEmerge, verifyEmerge } = require('../../_pkg/sync-emerge');
const { sanitizePackagedVisionEnv, APP_VERSION } = require('../../_pkg/pack');
const PKG_VERSION = require('../../package.json').version;

function makeFakeSrc() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'fg-mirror-src-'));
  const write = (rel, content) => {
    const p = path.join(root, rel);
    fs.mkdirSync(path.dirname(p), { recursive: true });
    fs.writeFileSync(p, content);
  };
  write('package.json', '{"name":"emerge-browser","version":"0.2.0"}\n');
  write('.env', 'VISION_MODEL=emerge-vl\nVISION_AUTOSTART=true\nVISION_LLAMA_SERVER=E:/build/pc/llama-server.exe\n');
  write('src/index.mjs', 'console.log("index v1");\n');
  write('src/old-dir/legacy.mjs', 'export const legacy = 1;\n');
  write('public/app.js', 'window.ok = 1;\n');
  write('node_modules/playwright-core/package.json', '{"name":"playwright-core","version":"1.55.0"}\n');
  return root;
}

test('镜像同步与哈希守卫：首次同步通过、篡改能检出、删源文件同步后清理陈旧文件与空目录', () => {
  const src = makeFakeSrc();
  const dest = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'fg-mirror-dst-')), 'emerge-browser');
  try {
    syncEmerge({ srcDir: src, destDir: dest });
    const ok = verifyEmerge({ srcDir: src, destDir: dest });
    assert.equal(ok.ok, true, JSON.stringify(ok));
    assert.equal(ok.checked, 6, '夹具镜像文件：src 2 + public 1 + package.json + .env + playwright package.json');

    // 1. 篡改镜像文件 → 守卫报 mismatched
    fs.writeFileSync(path.join(dest, 'src', 'index.mjs'), 'console.log("tampered");\n');
    assert.deepEqual(verifyEmerge({ srcDir: src, destDir: dest }).mismatched, ['src/index.mjs']);

    // 2. 镜像多出源仓没有的陈旧文件 → 守卫报 extra
    fs.mkdirSync(path.join(dest, 'src', 'stale'), { recursive: true });
    fs.writeFileSync(path.join(dest, 'src', 'stale', 'gone.mjs'), 'x');
    assert.deepEqual(verifyEmerge({ srcDir: src, destDir: dest }).extra, ['src/stale/gone.mjs']);

    // 3. 源仓删除 src/old-dir/legacy.mjs，镜像留着陈旧 legacy.mjs + gone.mjs → syncEmerge 精准清掉
    fs.rmSync(path.join(src, 'src', 'old-dir', 'legacy.mjs'));
    syncEmerge({ srcDir: src, destDir: dest });
    assert.equal(fs.existsSync(path.join(dest, 'src', 'old-dir')), false, '陈旧空目录应被移除');
    assert.equal(fs.existsSync(path.join(dest, 'src', 'stale')), false, '陈旧子目录应被移除');
    const after = verifyEmerge({ srcDir: src, destDir: dest });
    assert.equal(after.ok, true, JSON.stringify(after));
  } finally {
    fs.rmSync(src, { recursive: true, force: true, maxRetries: 3 });
    fs.rmSync(path.dirname(dest), { recursive: true, force: true, maxRetries: 3 });
  }
});

test('pack.js 安装包 .env 清洗：去掉打包机 3 个绝对路径键、保留通用项且源 .env 不动，版本号同源', () => {
  assert.equal(APP_VERSION, PKG_VERSION);
  const appDir = fs.mkdtempSync(path.join(os.tmpdir(), 'fg-pack-env-'));
  try {
    const envDir = path.join(appDir, 'resources', 'emerge-browser');
    fs.mkdirSync(envDir, { recursive: true });
    const envPath = path.join(envDir, '.env');
    const raw = [
      '# comment',
      'VISION_MODEL=emerge-vl',
      'VISION_AUTOSTART=true',
      'VISION_LLAMA_SERVER=E:\\涌现\\工具\\llama.cpp\\cuda\\llama-server.exe',
      'VISION_MODEL_PATH=E:\\LocalAI\\model.gguf',
      'VISION_MMPROJ_PATH=E:\\LocalAI\\mmproj.gguf',
      'VISION_TIMEOUT_MS=120000',
      '',
    ].join('\r\n');
    fs.writeFileSync(envPath, raw, 'utf8');
    sanitizePackagedVisionEnv(appDir);
    const cleaned = fs.readFileSync(envPath, 'utf8');
    assert.doesNotMatch(cleaned, /VISION_LLAMA_SERVER/);
    assert.doesNotMatch(cleaned, /VISION_MODEL_PATH/);
    assert.doesNotMatch(cleaned, /VISION_MMPROJ_PATH/);
    assert.doesNotMatch(cleaned, /E:[\\/]/);
    assert.match(cleaned, /VISION_MODEL=emerge-vl/);
    assert.match(cleaned, /VISION_AUTOSTART=true/);
    assert.match(cleaned, /VISION_TIMEOUT_MS=120000/);
    // 幂等：再清洗一次不累积注释/不损坏
    sanitizePackagedVisionEnv(appDir);
    assert.equal(fs.readFileSync(envPath, 'utf8'), cleaned);
  } finally {
    fs.rmSync(appDir, { recursive: true, force: true, maxRetries: 3 });
  }
});
