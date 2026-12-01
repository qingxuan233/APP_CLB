import re, sys
sys.stdout.reconfigure(encoding="utf-8")
d = open("D:/CODE/磁力播/_build/repository2-1.xml", "rb").read().decode("utf-8", "ignore")
for target in ("platforms;android-35", "build-tools;35.0.0", "platforms;android-36"):
    idx = d.find("<path>" + target + "</path>")
    print("==", target, "found" if idx >= 0 else "MISSING")
    if idx < 0:
        continue
    seg = d[idx: idx + 4000]
    for m in re.finditer(r"<url>([^<]+)</url>", seg):
        print("   ", m.group(1))
    for m in re.finditer(r"<zip>\s*<url>([^<]+)</url>", seg):
        print("   zip:", m.group(1))
