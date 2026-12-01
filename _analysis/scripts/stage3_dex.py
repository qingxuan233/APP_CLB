import json, os, sys, re, collections
from loguru import logger
logger.remove()
logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK

APK_P = "D:/CODE/磁力播/base.apk"
ROOT = "D:/CODE/磁力播/_analysis/report"
os.makedirs(ROOT, exist_ok=True)

a, dx_list, dx = AnalyzeAPK(APK_P)
d = dx_list[0]
out = {"dex_count": len(dx_list), "dex_version": getattr(d, "api_version", None)}

classes = list(d.get_classes())
out["class_count"] = len(classes)
pkgs = collections.Counter()
for c in classes:
    n = c.get_name()  # Lpkg/Cls;
    parts = n[1:-1].replace("/", ".").split(".")
    pkgs[".".join(parts[:3])] += 1

out["top_packages"] = [{"pkg": k, "classes": v} for k, v in pkgs.most_common(60)]

methods = 0
native = []
for c in classes:
    for m in c.get_methods():
        methods += 1
        if "native" in m.get_access_flags_string():
            native.append(c.get_name() + "->" + m.get_name())
out["method_count"] = methods
out["native_methods"] = native

strings = list(d.get_strings())
with open(os.path.join(ROOT, "dex_strings.txt"), "w", encoding="utf-8") as f:
    for s in strings:
        f.write(s + "\n")
out["string_count"] = len(strings)

URL_RE = re.compile(r"(https?://[^\s\"'<>]{4,200})")
urls = collections.Counter()
HOST_RE = re.compile(r"https?://([a-zA-Z0-9._-]+)")
hosts = collections.Counter()
for s in strings:
    for u in URL_RE.findall(s):
        urls[u] += 1
        h = HOST_RE.search(u)
        if h:
            hosts[h.group(1).lower()] += 1
out["url_count"] = len(urls)
out["urls"] = [{"url": u, "n": n} for u, n in urls.most_common(300)]
out["hosts"] = [{"host": h, "n": n} for h, n in hosts.most_common(150)]

with open(os.path.join(ROOT, "dex_summary.json"), "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
print("done classes=%d methods=%d urls=%d hosts=%d" % (len(classes), methods, len(urls), len(hosts)))
print(json.dumps(out["top_packages"], ensure_ascii=False, indent=0)[:2000])
