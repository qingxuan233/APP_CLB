import sys, re
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK
a, dl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")
d = dl[0]
cls = [c for c in d.get_classes() if c.get_name() == "Lcom/laisi/magent/player/ui/MainActivity;"][0]
cnt = 0
for m in cls.get_methods():
    code = m.get_code()
    if not code: continue
    for ins in code.get_bc().get_instructions():
        nm = ins.get_name()
        out = ins.get_output()
        if "const" in nm and cnt < 12:
            print(repr(nm), "|", repr(out)[:160])
            cnt += 1
        elif cnt >= 12:
            break
    if cnt >= 12: break
print("has get_string:", hasattr(ins, "get_string"))
if hasattr(ins, "get_string"):
    try: print("get_string()", ins.get_string())
    except Exception as e: print("gs err", repr(e))
