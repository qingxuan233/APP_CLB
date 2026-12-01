import zipfile, os
src = "D:/CODE/磁力播/_analysis/tools/j2.zip"
dst = "D:/CODE/磁力播/_analysis/tools/jadx"
z = zipfile.ZipFile(src)
names = z.namelist()
print("entries", len(names))
z.extractall(dst)
libdir = os.path.join(dst, "lib")
print("lib dir:", libdir, os.path.isdir(libdir))
if os.path.isdir(libdir):
    jars = sorted(os.listdir(libdir))
    print("jars", len(jars), jars[:6])
else:
    print("top:", os.listdir(dst)[:10])
