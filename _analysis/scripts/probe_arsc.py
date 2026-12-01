import sys
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
a = APK("D:/CODE/磁力播/base.apk")
arsc = a.get_android_resources()
print("type", type(arsc).__name__)
print("methods", [m for m in dir(arsc) if not m.startswith("_")][:60])
try:
    print("packages", arsc.get_packages_names())
except Exception as e:
    print("pkg err", repr(e))
try:
    strs = arsc.get_strings_resources()
    print("n_strings", len(strs))
    for d in strs[:5]:
        print(d)
except Exception as e:
    print("strings err", repr(e))
