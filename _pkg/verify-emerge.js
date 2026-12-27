'use strict';

/* 镜像一致性守卫：校验 emerge-browser/ 与涌现浏览器源仓一致（源文件哈希、无缺失、无陈旧多余代码）。 */

const { verifyEmerge, findSrc, DEST } = require('./sync-emerge');

try {
  const res = verifyEmerge();
  if (!res.ok) {
    console.error('[verify-emerge] 镜像与源仓不一致，请先执行：node _pkg/sync-emerge.js');
    console.error(JSON.stringify({ missing: res.missing, mismatched: res.mismatched, extra: res.extra }, null, 2));
    process.exit(1);
  }
  console.log(`[verify-emerge] OK：${res.checked} 个镜像文件哈希一致，无缺失/陈旧文件`);
  console.log(`  src=${findSrc()} -> dest=${DEST}`);
} catch (e) {
  console.error('[verify-emerge] 校验异常：' + (e && e.message ? e.message : e));
  process.exit(1);
}
