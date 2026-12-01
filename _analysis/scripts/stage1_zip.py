import json, os, zipfile, collections

APK = "D:/CODE/磁力播/base.apk"
ROOT = "D:/CODE/磁力播/_analysis"
UNZIP = os.path.join(ROOT, "unzipped")

zf = zipfile.ZipFile(APK)
infos = zf.infolist()

def bucket(name):
    if name.startswith("lib/"):
        return "native:" + name.split("/")[1]
    if name.endswith(".dex"):
        return "dex"
    if name.startswith("res/"):
        return "res" + (os.path.splitext(name)[1] or "<none>")
    if name.startswith("assets/"):
        return "assets" + (os.path.splitext(name)[1] or "<none>")
    if name.startswith("META-INF/"):
        return "meta-inf"
    if name in ("AndroidManifest.xml", "resources.arsc"):
        return name
    return "root" + (os.path.splitext(name)[1] or "<none>")

counts, sizes = collections.Counter(), collections.Counter()
for i in infos:
    b = bucket(i.filename)
    counts[b] += 1
    sizes[b] += i.compress_size

total_uncompressed = sum(i.file_size for i in infos)
total_compressed = sum(i.compress_size for i in infos)
big = sorted(((i.file_size, i.compress_size, i.filename) for i in infos), reverse=True)[:30]

os.makedirs(UNZIP, exist_ok=True)
for i in infos:
    zf.extract(i, UNZIP)

report = {
    "apk_bytes": os.path.getsize(APK),
    "entries": len(infos),
    "uncompressed_bytes": total_uncompressed,
    "compressed_bytes": total_compressed,
    "buckets": {k: {"count": counts[k], "compressed": sizes[k]} for k in sorted(counts)},
    "largest_entries": [{"size": s, "compressed": c, "name": n} for s, c, n in big],
}
os.makedirs(os.path.join(ROOT, "report"), exist_ok=True)
with open(os.path.join(ROOT, "report", "zip_inventory.json"), "w", encoding="utf-8") as f:
    json.dump(report, f, ensure_ascii=False, indent=1)
print(json.dumps(report, ensure_ascii=False, indent=1))
