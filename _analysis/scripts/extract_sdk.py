import zipfile, os, shutil, sys
sys.stdout.reconfigure(encoding="utf-8")
SDK = "D:/CODE/磁力播/_build/sdk"

def extract(zip_path, dest, rename_to=None):
    z = zipfile.ZipFile(zip_path)
    z.extractall(dest)
    root = z.namelist()[0].split("/")[0]
    src = os.path.join(dest, root)
    if rename_to:
        dst = os.path.join(dest, rename_to)
        if os.path.isdir(dst):
            shutil.rmtree(dst)
        os.rename(src, dst)
        print("renamed", root, "->", rename_to)
    else:
        print("kept", root)

os.makedirs(os.path.join(SDK, "platforms"), exist_ok=True)
os.makedirs(os.path.join(SDK, "build-tools"), exist_ok=True)
extract("D:/CODE/磁力播/_build/platform-35.zip", os.path.join(SDK, "platforms"))
extract("D:/CODE/磁力播/_build/build-tools-35.zip", os.path.join(SDK, "build-tools"), "35.0.0")

print("android.jar:", os.path.exists(os.path.join(SDK, "platforms/android-35/android.jar")))
bt = os.path.join(SDK, "build-tools/35.0.0")
print("build-tools entries:", sorted(os.listdir(bt))[:12])
print("aapt2:", os.path.exists(os.path.join(bt, "aapt2.exe")))
print("d8:", os.path.exists(os.path.join(bt, "d8.bat")) or os.path.exists(os.path.join(bt, "lib/d8.jar")))
