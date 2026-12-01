import zipfile, sys, os, glob
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK

p = sorted(glob.glob("D:/CODE/磁力播/magnet-player/app/build/outputs/apk/release/signed_v22/*.apk"))[0]
a = APK(p)
print("apk:", os.path.basename(p), "bytes:", os.path.getsize(p))
print("pkg:", a.get_package(), "ver:", a.get_androidversion_name(), a.get_androidversion_code())
print("sdk:", a.get_min_sdk_version(), "->", a.get_target_sdk_version())
print("v1/v2/v3:", a.is_signed_v1(), a.is_signed_v2(), a.is_signed_v3())
z = zipfile.ZipFile(p)
names = z.namelist()
dex_names = [n for n in names if n.endswith(".dex") and "/" not in n]
dex = b"".join(z.read(n) for n in dex_names)
for probe in (
    b"com/teaching/magnetplayer/App",
    b"com/teaching/magnetplayer/engine/XunleiEngine",
    b"com/teaching/magnetplayer/engine/LocalStreamServer",
    b"com/teaching/magnetplayer/ui/PlayerActivity",
    b"com/google/android/gms/ads",
):
    print("  contains", probe.decode(), "->", probe in dex)
print("assets:", [n for n in names if n.startswith("assets/")])
print("libs:", [n for n in names if n.startswith("lib/")])
print("netsec:", "res/xml/network_security_config.xml" in names)
