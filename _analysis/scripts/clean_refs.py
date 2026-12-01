import json, sys
sys.stdout.reconfigure(encoding="utf-8")
rows = json.load(open("D:/CODE/磁力播/_analysis/report/app_string_refs.json", encoding="utf-8"))

def ok(s, n=160):
    if not isinstance(s, str): return False
    if len(s) > n: return False
    for ch in s:
        o = ord(ch)
        if o < 32: return False
        if 0x0E00 <= o <= 0x0E7F: return False
        if 0x0600 <= o <= 0x06FF: return False
        if 0x0300 <= o <= 0x036F: return False
        if 0x200B <= o <= 0x200F: return False
        if 0x0700 <= o <= 0x07FF: return False
        if 0x0800 <= o <= 0x08FF: return False
    return True

lines = []
last = None
for r in rows:
    if r.get("kind") != "str":
        continue
    cls, m, v = r["cls"], r["m"], r["val"]
    if not ok(cls) or not ok(m) or not ok(v):
        continue
    if (cls, m) != last:
        lines.append("")
        lines.append(cls + " :: " + m)
        last = (cls, m)
    lines.append("   " + v)
open("D:/CODE/磁力播/_analysis/report/app_strings_clean.txt", "w", encoding="utf-8").write(chr(10).join(lines))
print("kept lines", len(lines))
