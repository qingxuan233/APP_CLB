import json, sys, collections
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK

a, dl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")
d = dl[0]
APP = "Lcom/laisi/magent/"
rows = []
edges = collections.defaultdict(lambda: collections.Counter())
sdk_prefixes = ["Lcom/xunlei/", "Lcom/google/android/gms/ads", "Lcom/just/agentweb", "Ltcking/",
                "Lcom/download/library", "Lorg/greenrobot", "Lcom/cpiz/", "Lorg/jsoup/", "Lokhttp3/",
                "Lcom/seven/common", "Lio/reactivex", "Lcom/bumptech/glide", "Landroidx/", "Landroid/support/"]

for c in d.get_classes():
    n = c.get_name()
    if not n.startswith(APP):
        continue
    cn = n[1:-1].replace("/", ".")
    for m in c.get_methods():
        code = m.get_code()
        if code is None:
            continue
        mn = m.get_name()
        try:
            insns = code.get_bc().get_instructions()
        except Exception as e:
            rows.append({"cls": cn, "m": mn, "kind": "err", "val": repr(e)})
            continue
        for ins in insns:
            nm = ins.get_name()
            out = ins.get_output()
            if "const-string" in nm:
                i = out.find(chr(34))
                j = out.rfind(chr(34))
                if i != -1 and j > i:
                    rows.append({"cls": cn, "m": mn, "kind": "str", "val": out[i+1:j]})
            elif nm.startswith("invoke"):
                k = out.find("->")
                if k >= 0:
                    left = out[:k]
                    p = left.rfind("L")
                    if p >= 0:
                        callee = left[p:] + "->" + out[k+2:].split("(")[0].rstrip(";")
                        for pre in sdk_prefixes:
                            if callee.startswith(pre):
                                edges[cn][pre] += 1
                                break

json.dump(rows, open("D:/CODE/磁力播/_analysis/report/app_string_refs.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)

grouped = collections.OrderedDict()
for r in rows:
    if r.get("kind") == "str":
        grouped.setdefault((r["cls"], r["m"]), []).append(r["val"])

out = []
for (cls, m), vals in grouped.items():
    out.append(cls + " :: " + m)
    seen = set()
    for v in vals:
        if v in seen: continue
        seen.add(v)
        out.append("    " + v)
open("D:/CODE/磁力播/_analysis/report/app_string_refs.txt", "w", encoding="utf-8").write(chr(10).join(out))

lines = []
for cls, cnt in edges.items():
    lines.append(cls + "  ->  " + ", ".join(k + "(" + str(v) + ")" for k, v in cnt.most_common()))
open("D:/CODE/磁力播/_analysis/report/app_sdk_edges.txt", "w", encoding="utf-8").write(chr(10).join(lines))
print("strings", len(rows), "classes_with_edges", len(edges))
