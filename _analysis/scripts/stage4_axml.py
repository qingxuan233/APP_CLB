import sys, os
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
a = APK("D:/CODE/磁力播/base.apk")
axml = a.get_android_manifest_axml()
raw = axml.get_xml()
out = "D:/CODE/磁力播/_analysis/report/AndroidManifest.xml"
with open(out, "wb") as f:
    f.write(raw)
print("wrote", out, len(raw))
