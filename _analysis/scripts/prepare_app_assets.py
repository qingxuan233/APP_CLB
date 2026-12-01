import shutil, os, sys
sys.stdout.reconfigure(encoding="utf-8")
ROOT = "D:/CODE/磁力播/magnet-player/app/src/main"
os.makedirs(os.path.join(ROOT, "assets"), exist_ok=True)
os.makedirs(os.path.join(ROOT, "jniLibs/armeabi-v7a"), exist_ok=True)
shutil.copyfile("D:/CODE/磁力播/_analysis/unzipped/classes.dex", os.path.join(ROOT, "assets/xunlei-sdk.dex"))
libs = ["libxl_thunder_sdk.so", "libxluagc.so", "libxl_stat.so"]
for lib in libs:
    shutil.copyfile("D:/CODE/磁力播/_analysis/unzipped/lib/armeabi-v7a/" + lib, os.path.join(ROOT, "jniLibs/armeabi-v7a", lib))
print("asset dex bytes", os.path.getsize(os.path.join(ROOT, "assets/xunlei-sdk.dex")))
for lib in libs:
    print("so", lib, os.path.getsize(os.path.join(ROOT, "jniLibs/armeabi-v7a", lib)))
