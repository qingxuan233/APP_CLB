#!/usr/bin/env python3
"""检查 docs 与根 README 中的相对链接是否有效。失败退出码 1。"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LINK = re.compile(r"\[[^\]]*\]\(([^)]+)\)")
SCAN_DIRS = ["docs"]
SCAN_FILES = ["README.md", "AGENTS.md"]


def iter_targets():
    for d in SCAN_DIRS:
        for base, _, files in os.walk(os.path.join(ROOT, d)):
            for f in files:
                if f.endswith(".md"):
                    yield os.path.join(base, f)
    for f in SCAN_FILES:
        p = os.path.join(ROOT, f)
        if os.path.exists(p):
            yield p


def main():
    broken = []
    for path in iter_targets():
        with open(path, encoding="utf-8") as fh:
            text = fh.read()
        for m in LINK.finditer(text):
            target = m.group(1).split("#")[0].strip()
            if not target or target.startswith(("http://", "https://", "mailto:")):
                continue
            resolved = os.path.normpath(os.path.join(os.path.dirname(path), target))
            if not os.path.exists(resolved):
                broken.append((os.path.relpath(path, ROOT), target))
    if broken:
        print("broken links:")
        for src, tgt in broken:
            print("  " + src + " -> " + tgt)
        return 1
    print("all relative links OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
