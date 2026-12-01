import sys
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK
a, dl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")
d = dl[0]
cls = [c for c in d.get_classes() if c.get_name() == "Lcom/laisi/magent/player/ui/MainActivity;"][0]
m = cls.get_methods()[0]
print("method", m.get_name())
code = m.get_code()
print("code type", type(code).__name__)
print("code attrs", [x for x in dir(code) if not x.startswith("_")])
if code is not None:
    bc = code.get_bc()
    print("bc type", type(bc).__name__)
    print("bc attrs", [x for x in dir(bc) if not x.startswith("_")][:20])
    try:
        print("len bc", len(bc))
        b2 = bc.get_bc() if hasattr(bc, "get_bc") else bc
        print("b2 type", type(b2).__name__)
        print("b2 len", len(b2) if hasattr(b2, "__len__") else "n/a")
        idx = 0
        for ins in b2:
            print(idx, ins.get_name(), ins.get_output()[:100])
            idx += 1
            if idx > 8: break
    except Exception as e:
        print("bc iter err", repr(e))
