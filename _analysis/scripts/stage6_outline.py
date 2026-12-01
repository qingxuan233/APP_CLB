import json
p = "D:/CODE/磁力播/_analysis/report/app_classes.json"
d = json.load(open(p, encoding="utf-8"))
lines = []
for e in d:
    lines.append("")
    lines.append("### %s  (super=%s, kind=%s)  methods=%d fields=%d" % (e["name"], e["super"], e["kind"], len(e["methods"]), len(e["fields"])))
    for m in e["methods"]:
        acc = m["acc"].replace(" ", "")
        lines.append("  %-14s %s%s" % (acc, m["n"], m["d"]))
    for f in e["fields"]:
        lines.append("  [f] %-12s %s : %s" % (f["acc"].replace(" ", ""), f["n"], f["t"]))
out = "D:/CODE/磁力播/_analysis/report/app_outline.txt"
open(out, "w", encoding="utf-8").write("\n".join(lines))
print("outline lines", len(lines))
