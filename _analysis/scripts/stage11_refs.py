import json, sys, re, collections
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK

a, dl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")
d = dl[0]
APP = "Lcom/laisi/magent/"
STR_RE = re.compile(r"'((?:[^'\\]|\\.)*)'")
INV_RE = re.compile(r"(L[\w/$]+;->[\w<>$]+)")

strings_rows = []
edges = collections.defaultdict(lambda: collections.Counter())
sdk_prefixes = ["Lcom/xunlei/", "Lcom/google/android/gms/ads", "Lcom/just/agentweb", "Ltcking/",
                "Lcom/download/library", "Lorg/greenrobot", "Lcom/cpiz/", "Lorg/jsoup/", "Lokhttp3/",
                "Lcom/seven/common", "Lio/reactivex", "Lcom/bumptech/glide", "ButterKnife", "Lcom/afollestad",
                "Lde/hdodenhof", "Lcom/google/gson", "Landroidx/", "Landroid/support/"]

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
            bc = code.get_bc()
            insns = bc.get_instructions()
        except Exception as e:
            strings_rows.append({"cls": cn, "m": mn, "kind": "err", "val": repr(e)})
            continue
        for ins in insns:
            nm = ins.get_name()
            if "const-string" in nm:
                out = ins.get_output()
                mm = STR_RE.findall(out)
                if mm:
                    strings_rows.append({"cls": cn, "m": mn, "kind": "str", "val": mm[0]})
            elif nm.startswith("invoke"):
                out = ins.get_output()
                mm = INV_RE.findall(out)
                if mm:
                    callee = mm[0]
                    for p in sdk_prefixes:
                        if callee.startswith(p):
                            edges[cn][p] += 1
                            break

with open("D:/CODE/磁力播/_analysis/report/app_string_refs.json", "w", encoding="utf-8") as f:
    json.dump(strings_rows, f, ensure_ascii=False, indent=1)

grouped = collections.defaultdict(list)
for r in strings_rows:
    if r["kind"] == "str":
        grouped[(r["cls"], r["m"])].append(r["val"])
lines = []
for (cls, m), vals in grouped.items():
    lines.append("%s :: %s" % (cls, m))
    seen = []
    for v in vals:
        if v in seen: continue
        seen.append(v)
        lines.append("    " + repr(v))
open("D:/CODE/磁力播/_analysis/report/app_string_refs.txt", "w", encoding="utf-8").write("\n".join(lines))

el = []
for cls, cnt in edges.items():
    el.append(cls + "  ->  " + ", ".join("%s(%d)" % (k, v) for k, v in cnt.most_common()))
open("D:/CODE/磁力播/_analysis/report/app_sdk_edges.txt", "w", encoding="utf-8").write("\n".join(el))
print("strings", len(strings_rows), "classes_with_edges", len(edges), "sdk_edge_lines", len(el))
