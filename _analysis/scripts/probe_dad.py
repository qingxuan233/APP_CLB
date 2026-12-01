import sys
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.misc import AnalyzeAPK
a, dl, dx = AnalyzeAPK("D:/CODE/磁力播/base.apk")

target = None
for c in dl[0].get_classes():
    if c.get_name() == "Lcom/laisi/magent/player/ui/GetDataActivity;":
        target = c
        break
print("found", target is not None)
if target:
    src = None
    try:
        from androguard.decompiler.dad import DecompilerDAD
        dec = DecompilerDAD(dl[0], dx)
        src = dec.get_source_class(target)
    except Exception as e:
        print("DAD-class err", repr(e))
    if not src:
        try:
            m = target.get_methods()[0]
            mx = dx.get_method(m)
            src = mx.source()
            print("method source ok")
        except Exception as e:
            print("mx.source err", repr(e))
    print((src or "EMPTY")[:2500])
