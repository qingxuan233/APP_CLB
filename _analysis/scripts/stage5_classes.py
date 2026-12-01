import json, os, re, sys, collections
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK

ROOT = "D:/CODE/磁力播/_analysis/report"
os.makedirs(ROOT, exist_ok=True)
a, dxl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")
d = dxl[0]

allcls = []
for c in d.get_classes():
    allcls.append(c.get_name())
allcls.sort()
with open(os.path.join(ROOT, "classes_all.txt"), "w", encoding="utf-8") as f:
    f.write("\n".join(allcls))

APP = "Lcom/laisi/magent/"
detail = []
for c in d.get_classes():
    n = c.get_name()
    if not n.startswith(APP):
        continue
    t = c.get_class_type() if hasattr(c, "get_class_type") else ""
    entry = {"name": n[1:-1].replace("/", "."), "super": (c.get_superclassname()[1:-1].replace("/", ".") if c.get_superclassname() else None), "kind": t}
    ms = []
    for m in c.get_methods():
        ms.append({"n": m.get_name(), "d": m.get_descriptor(), "acc": m.get_access_flags_string()})
    entry["methods"] = ms
    fs = []
    for fld in c.get_fields():
        fs.append({"n": fld.get_name(), "t": fld.get_descriptor(), "acc": fld.get_access_flags_string()})
    entry["fields"] = fs
    detail.append(entry)

with open(os.path.join(ROOT, "app_classes.json"), "w", encoding="utf-8") as f:
    json.dump(detail, f, ensure_ascii=False, indent=1)
print("classes", len(allcls), "app_classes", len(detail))
