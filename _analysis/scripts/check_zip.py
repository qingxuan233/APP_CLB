import zipfile, os
p = "D:/CODE/磁力播/_analysis/tools/jadx-1.5.7.zip"
print("size", os.path.getsize(p))
try:
    z = zipfile.ZipFile(p)
    names = z.namelist()
    print("ok zip, entries", len(names), names[:5])
except Exception as e:
    print("INVALID", e)
    with open(p, "rb") as f:
        head = f.read(200)
    print(head[:120])
