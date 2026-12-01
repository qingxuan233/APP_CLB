import zipfile, sys, os
sys.stdout.reconfigure(encoding="utf-8")
for p in ("D:/CODE/磁力播/_build/platform-35.zip", "D:/CODE/磁力播/_build/build-tools-35.zip"):
    z = zipfile.ZipFile(p)
    names = z.namelist()
    print("==", os.path.basename(p), len(names), names[:3])
    root = names[0].split("/")[0]
    print("   root:", root)
