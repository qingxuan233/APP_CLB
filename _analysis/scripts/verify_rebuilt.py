import sys, glob, os
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
cands = sorted(glob.glob("D:/CODE/磁力播/_rebuild/dist/*.apk"))
if not cands:
    print("NO APK")
for p in cands:
    print("==", os.path.basename(p), os.path.getsize(p))
    try:
        a = APK(p)
        print("   pkg", a.get_package(), "ver", a.get_androidversion_name(), a.get_androidversion_code())
        print("   min/target", a.get_min_sdk_version(), a.get_target_sdk_version())
        print("   v2", a.is_signed_v2(), "v3", a.is_signed_v3())
        certs = a.get_certificates()
        print("   certs", len(certs), certs[0].sha256.hex() if certs else "-")
        print("   activities", len(a.get_activities() or []), "debuggable", a.get_attribute_value("application", "debuggable") if hasattr(a, "get_attribute_value") else "?")
    except Exception as e:
        print("   ERR", repr(e))
