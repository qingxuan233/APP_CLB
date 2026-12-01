import sys, json
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK
a, dl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")
d = dl[0]
cls = [c for c in d.get_classes() if c.get_name() == "Lcom/laisi/magent/player/ui/MainActivity;"][0]
m = cls.get_methods()[0]
mx = dx.get_method(m)
print("mx type", type(mx).__name__)
insns = mx.get_instructions()
print("n insns", len(insns))
if insns:
    i0 = insns[0]
    print("ins type", type(i0).__name__)
    print("name", i0.get_name())
    print("output", i0.get_output()[:120])
    print("methods", [x for x in dir(i0) if not x.startswith("_")][:25])
    if hasattr(i0, "get_literals"):
        print("literals", i0.get_literals())
