import sys, re, os
sys.stdout.reconfigure(encoding="utf-8")
LIBS = ["libxl_thunder_sdk.so", "libxluagc.so", "libxl_stat.so"]
BASE = "D:/CODE/磁力播/_analysis/unzipped/lib/armeabi-v7a/"
KEY = ("thunder", "xunlei", "xl_", "p2p", "tracker", "license", "appkey", "http", "dcdn", "peer", "sdk_version", "build")
out = []
for lib in LIBS:
    p = os.path.join(BASE, lib)
    data = open(p, "rb").read()
    strs = re.findall(rb"[ -~]{6,200}", data)
    hits = []
    for s in strs:
        t = s.decode("latin-1")
        if any(k in t.lower() for k in KEY) and len(t) < 160:
            hits.append(t)
    uniq = []
    for h in hits:
        if h not in uniq:
            uniq.append(h)
    out.append("=== " + lib + "  size=" + str(len(data)) + "  strings=" + str(len(strs)) + "  hits=" + str(len(uniq)))
    out.extend(["   " + h for h in uniq[:120]])
open("D:/CODE/磁力播/_analysis/report/native_strings.txt", "w", encoding="utf-8").write(chr(10).join(out))
print("native hits written", len(out))
