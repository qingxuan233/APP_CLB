import json, sys
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
a = APK("D:/CODE/磁力播/base.apk")
arsc = a.get_android_resources()
pkg = "com.laisi.magent.player"
out = {}
def try_plain():
    sr = arsc.get_string_resources(pkg)
    d = {}
    if isinstance(sr, dict):
        for k, v in sr.items():
            d[str(k)] = v if isinstance(v, str) else json.dumps(v, default=str)
    else:
        for item in sr:
            if isinstance(item, dict):
                k = item.get("key") or item.get("name")
                v = item.get("value", item.get("default"))
                if k is not None:
                    d[str(k)] = v if isinstance(v, str) else json.dumps(v, default=str)
            else:
                d[str(item)] = ""
    return d
try:
    out["plain"] = try_plain()
except Exception as e:
    out["plain_err"] = repr(e)

# 解析后的字符串(按语言配置)
try:
    rs = arsc.get_resolved_strings()
    pk = rs.get(pkg, {})
    out["configs"] = list(pk.keys())
    for cfg, mp in pk.items():
        if isinstance(mp, dict):
            conv = {}
            for k, v in mp.items():
                if isinstance(v, str):
                    conv[str(k)] = v
                elif isinstance(v, (list, tuple)) and len(v) >= 1 and isinstance(v[0], str):
                    conv[str(k)] = v[0]
            out["cfg_" + str(cfg)] = conv
except Exception as e:
    out["resolved_err"] = repr(e)

with open("D:/CODE/磁力播/_analysis/report/res_strings.json", "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=1, default=str)
print("plain", len(out.get("plain", {})), "configs", out.get("configs"))
