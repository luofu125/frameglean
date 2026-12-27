"""把 E:\\视频提取 里的发布内容打成 zip（内部路径保持「视频提取\\...」）

只收成品目录、使用说明和图标；源码、_pkg、_test、bin/models、node_modules 不进包。
已经量化过的模型压不动，用 STORED 跳过，省一大截时间。
.lnk 是绝对路径的快捷方式，换机器就失效，不放进包里。

用法：python make-zip.py [输出zip路径]
不传参数时输出到环境变量 FG_RELEASE_DIR（默认 E:\\涌现\\发布）下的 FrameGlean-<package.json版本>-windows-amd64-portable.zip。
"""

import json
import os
import sys
import time
import zipfile
from pathlib import Path

SRC = Path(r"E:\视频提取")
DEFAULT_OUT_DIR = Path(r"E:\涌现\发布")


def resolve_out() -> Path:
    """命令行参数优先；否则用 FG_RELEASE_DIR 目录 + package.json 版本号拼默认文件名。"""
    if len(sys.argv) > 1:
        return Path(sys.argv[1]).resolve()
    out_dir = Path(os.environ.get("FG_RELEASE_DIR") or str(DEFAULT_OUT_DIR))
    version = json.loads((SRC / "package.json").read_text(encoding="utf-8")).get("version", "0.0.0")
    return out_dir / f"FrameGlean-{version}-windows-amd64-portable.zip"


# 发布内容白名单（相对 SRC）
INCLUDE = ("FrameGlean", "使用说明.txt", "图标.png")
SKIP_SUFFIX = {".lnk"}
STORE_SUFFIX = {".bin"}


def main() -> int:
    OUT = resolve_out()
    if not SRC.is_dir():
        print("源目录不存在:", SRC)
        return 1
    OUT.parent.mkdir(parents=True, exist_ok=True)
    if OUT.exists():
        OUT.unlink()

    paths = []
    for item in INCLUDE:
        p = SRC / item
        if p.is_file():
            paths.append(p)
        elif p.is_dir():
            paths.extend(sorted(q for q in p.rglob("*") if q.is_file()))

    t0 = time.time()
    count = 0
    raw = 0

    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for p in paths:
            if p.suffix.lower() in SKIP_SUFFIX:
                continue
            arc = p.relative_to(SRC.parent).as_posix()
            comp = (
                zipfile.ZIP_STORED
                if p.suffix.lower() in STORE_SUFFIX
                else zipfile.ZIP_DEFLATED
            )
            z.write(p, arc, compress_type=comp)
            count += 1
            raw += p.stat().st_size

    size = OUT.stat().st_size
    print(f"文件 {count} 个，原始 {raw / 1048576:.0f} MB -> zip {size / 1048576:.0f} MB")
    print(f"耗时 {time.time() - t0:.1f}s")
    print(OUT)
    return 0


if __name__ == "__main__":
    sys.exit(main())
