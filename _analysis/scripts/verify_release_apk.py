import zipfile, sys, os, glob
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
cands = sorted(glob.glob("D:/CODE/磁力播/magnet-player/app/build/outputs/apk/release/signed/*.apk"))
print("signed apks:", [(os.path.basename(c), os.path.getsize(c)) for c in cands])
for p in cands:
    a = APK(p)
    print("pkg", a.get_package(), "target", a.get_target_sdk_version(), "min", a.get_min_sdk_version())
    print("v1/v2/v3:", a.is_signed_v1(), a.is_signed_v2(), a.is_signed_v3())
    z = zipfile.ZipFile(p)
    names = z.namelist()
    print("entries", len(names), "dex", [n for n in names if n.endswith(".dex") and "/" not in n])
    dex = b"".join(z.read(n) for n in names if n.endswith(".dex") and "/" not in n)
    for probe in (b"com/teaching/magnetplayer/engine/XunleiEngine", b"com/teaching/magnetplayer/engine/DelegatingPackageManager", b"com/xunlei/downloadlib/XLTaskHelper", b"xunlei-sdk.dex"):
        print("  ", probe.decode(), "->", probe in dex if probe.startswith(b"com") else probe in b"".join(names).encode())
    print("  libs:", [n for n in names if n.startswith("lib/")])
    print("  asset dex:", "assets/xunlei-sdk.dex" in names)
