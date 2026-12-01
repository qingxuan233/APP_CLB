import json, os, sys, traceback
from loguru import logger
logger.remove()
logger.add(sys.stderr, level="ERROR")

from androguard.core.apk import APK

APK_P = "D:/CODE/磁力播/base.apk"
OUT = "D:/CODE/磁力播/_analysis/report/manifest.json"

a = APK(APK_P)

def safe(fn):
    try:
        return fn()
    except Exception as e:
        return "ERR:" + repr(e)

out = {}
out["package"] = safe(lambda: a.get_package())
out["app_name"] = safe(lambda: a.get_app_name())
out["version_name"] = safe(lambda: a.get_androidversion_name())
out["version_code"] = safe(lambda: a.get_androidversion_code())
out["min_sdk"] = safe(lambda: a.get_min_sdk_version())
out["target_sdk"] = safe(lambda: a.get_target_sdk_version())
out["main_activity"] = safe(lambda: a.get_main_activity())
out["activities"] = safe(lambda: sorted(a.get_activities()))
out["services"] = safe(lambda: sorted(a.get_services()))
out["receivers"] = safe(lambda: sorted(a.get_receivers()))
out["providers"] = safe(lambda: sorted(a.get_providers()))
out["permissions"] = safe(lambda: sorted(a.get_permissions()))
out["declared_permissions"] = safe(lambda: sorted(a.get_declared_permissions()))
out["libraries"] = safe(lambda: a.get_libraries())
out["certificates"] = safe(lambda: [{"subject": c.subject.rfc4514_string(), "issuer": c.issuer.rfc4514_string(), "sha256": c.sha256.hex()} for c in a.get_certificates()])
out["is_signed_v2"] = safe(lambda: a.is_signed_v2())
out["is_signed_v3"] = safe(lambda: a.is_signed_v3())
out["files"] = safe(lambda: sorted(a.get_files()))

with open(OUT, "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
print(json.dumps(out, ensure_ascii=False, indent=1))
