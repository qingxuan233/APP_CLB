import zipfile, sys
sys.stdout.reconfigure(encoding="utf-8")
p = "D:/CODE/磁力播/magnet-player/app/build/outputs/apk/release/signed/app-release-aligned-signed.apk"
z = zipfile.ZipFile(p)
names = z.namelist()
print("entries", len(names))
print("assets:", [n for n in names if n.startswith("assets/")])
print("libs:", [n for n in names if n.startswith("lib/")])
sdk = "assets/xunlei-sdk.dex" in names
info = z.getinfo("assets/xunlei-sdk.dex") if sdk else None
print("asset dex present:", sdk, "bytes:", info.file_size if info else 0, "compressed:", info.compress_size if info else 0)
for n in ("lib/armeabi-v7a/libxl_thunder_sdk.so", "lib/armeabi-v7a/libxluagc.so", "lib/armeabi-v7a/libxl_stat.so"):
    print(n, "present:", n in names)
print("manifest snippet check: usesCleartextTraffic", b"usesCleartextTraffic" in z.read("AndroidManifest.xml"))
