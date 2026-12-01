import os, re, subprocess, sys
sys.stdout.reconfigure(encoding="utf-8")
ROOT = r"D:/CODE/磁力播"
DOCS = os.path.join(ROOT, "docs")

MAP = {
    "00-执行摘要.md": "00-summary.md",
    "01-APK静态解构报告.md": "10-apk-deconstruction.md",
    "02-风险与合规清单.md": "11-risk-register.md",
    "03-重构与优化路线图.md": "12-refactor-roadmap.md",
    "04-重建工程基线.md": "13-rebuild-baseline.md",
    "05-教学科研改造方案.md": "14-teaching-lab.md",
    "06-重构实现说明.md": "15-implementation-notes.md",
}

# 1. git mv
for old, new in MAP.items():
    src = os.path.join(DOCS, old)
    dst = os.path.join(DOCS, new)
    if os.path.exists(src):
        subprocess.run(["git", "mv", f"docs/{old}", f"docs/{new}"], cwd=ROOT, check=False)
        print("mv", old, "->", new)

# 2. rewrite references in all md files
changed = []
for base, _, files in os.walk(ROOT):
    if ".git" in base or "build" in base or "node_modules" in base:
        continue
    for f in files:
        if not f.endswith(".md"):
            continue
        p = os.path.join(base, f)
        try:
            text = open(p, encoding="utf-8").read()
        except Exception:
            continue
        orig = text
        for old, new in MAP.items():
            text = text.replace(old, new)
        if text != orig:
            open(p, "w", encoding="utf-8").write(text)
            changed.append(os.path.relpath(p, ROOT))
print("rewritten:", changed)

# 3. broken link check
pat = re.compile(r"\[[^\]]*\]\(([^)]+)\)")
broken = []
for base, _, files in os.walk(DOCS):
    for f in files:
        if not f.endswith(".md"):
            continue
        p = os.path.join(base, f)
        for m in pat.finditer(open(p, encoding="utf-8").read()):
            target = m.group(1).split("#")[0]
            if not target or target.startswith(("http", "mailto:")):
                continue
            resolved = os.path.normpath(os.path.join(base, target))
            if not os.path.exists(resolved):
                broken.append((os.path.relpath(p, ROOT), target))
print("broken:", broken)
