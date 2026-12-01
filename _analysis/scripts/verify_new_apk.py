import zipfile, sys, os
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
p = "D:/CODE/磁力播/magnet-player/app/build/outputs/apk/debug/app-debug.apk"
z = zipfile.ZipFile(p)
names = z.namelist()
print("entries", len(names), "size", os.path.getsize(p))
print("has sdk dex:", [n for n in names if n.endswith("xunlei-sdk.dex")])
print("libs:", [n for n in names if n.startswith("lib/")])
print("dex files:", [n for n in names if n.endswith(".dex")])
info = z.getinfo("assets/xunlei-sdk.dex") if "assets/xunlei-sdk.dex" in names else None
if info: print("sdk dex stored:", info.file_size, "compressed:", info.compress_size)
a = APK(p)
print("pkg", a.get_package(), a.get_androidversion_name(), a.get_androidversion_code())
print("min/target", a.get_min_sdk_version(), a.get_target_sdk_version())
print("perms", a.get_permissions())
print("activities", [x.split(".")[-1] for x in (a.get_activities() or [])])
print("services", [x.split(".")[-1] for x in (a.get_services() or [])])
