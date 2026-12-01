import json, collections
d = json.load(open("D:/CODE/磁力播/_analysis/report/app_classes.json", encoding="utf-8"))
tree = collections.defaultdict(list)
for e in d:
    n = e["name"]
    parts = n.split(".")
    # package = all but last; for inner classes keep as is
    pkg = ".".join(parts[:-1]) if len(parts) > 1 else ""
    if "$" in n:
        pkg = n.rsplit("$", 1)[0].rsplit(".", 1)[0]
    simple = n[len(pkg)+1:] if pkg else n
    tree[pkg].append((simple, e["super"], len(e["methods"])))
lines = []
for pkg in sorted(tree):
    lines.append("")
    lines.append("[ %s ]  (%d classes)" % (pkg, len(tree[pkg])))
    for simple, sup, m in sorted(tree[pkg]):
        sup_s = (sup or "").split(".")[-1]
        lines.append("   %-46s <- %-34s m=%d" % (simple, sup_s, m))
open("D:/CODE/磁力播/_analysis/report/app_tree.txt", "w", encoding="utf-8").write("\n".join(lines))
print("\n".join(lines)[:200])
print("pkgs:", len(tree))
