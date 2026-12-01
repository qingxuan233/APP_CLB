import json, sys, zipfile
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK

OUT = "D:/CODE/磁力播/_analysis/report/strings_dump.json"
zf = zipfile.ZipFile("D:/CODE/磁力播/base.apk")
names = zf.namelist()
v = [n for n in names if "values" in n]
print("values entries:", len(v), v[:10])

a = APK("D:/CODE/磁力播/base.apk")
arsc = a.get_android_resources()
out = {"values_entries": v[:20]}
try:
    sr = arsc.get_string_resources()
    out["sr_type"] = str(type(sr))
    out["sr_len"] = len(sr)
    out["sr_sample"] = json.loads(json.dumps(sr[:3], default=str)) if hasattr(sr, "__getitem__") else None
except Exception as e:
    out["sr_err"] = repr(e)

# 解析资源 id 与字符串
try:
    allstr = {}
    for pid in arsc.get_packages_names():
        pkg = arsc.packages[pid]
        for typ, items in []:
            pass
    out["packages"] = arsc.get_packages_names()
except Exception as e:
    out["pkg_err"] = repr(e)

# 直接尝试按 id 取 app label
try:
    vals = arsc.get_resolved_strings()
    out["resolved_type"] = str(type(vals))
    out["resolved_keys"] = list(vals.keys()) if isinstance(vals, dict) else None
except Exception as e:
    out["resolved_err"] = repr(e)

with open(OUT, "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=1, default=str)
print("written", OUT)
