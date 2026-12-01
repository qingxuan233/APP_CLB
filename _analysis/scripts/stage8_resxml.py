import os, glob, sys
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.axml import AXMLPrinter

UNZ = "D:/CODE/磁力播/_analysis/unzipped"
OUT = "D:/CODE/磁力播/_analysis/report/res_xml"
os.makedirs(OUT, exist_ok=True)

targets = []
for pat in ["res/xml/*.xml", "res/values*/**/*.xml", "res/values*/strings.xml", "res/layout/*.xml"]:
    targets += glob.glob(os.path.join(UNZ, pat))
targets = sorted(set(targets))
print("targets", len(targets))
ok = 0
for p in targets:
    try:
        with open(p, "rb") as f:
            raw = f.read()
        xml = AXMLPrinter(raw).get_xml()
        rel = os.path.relpath(p, UNZ).replace("/", "__").replace("\\", "__")
        with open(os.path.join(OUT, rel + ".txt"), "w", encoding="utf-8") as f:
            f.write(xml.decode("utf-8", "ignore") if isinstance(xml, bytes) else xml)
        ok += 1
    except Exception as e:
        print("fail", p, repr(e)[:120])
print("decoded", ok)
print(sorted(os.listdir(OUT))[:20])
