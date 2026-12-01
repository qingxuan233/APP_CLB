import sys
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK
a = APK("D:/CODE/磁力播/base.apk")
arsc = a.get_android_resources()
for rid in (0x7f130000, 0x7f130001, 0x7f130002, 0x7f130003):
    try:
        name = arsc.get_resource_xml_name(rid)
    except Exception as e:
        name = "ERR " + repr(e)
    print(hex(rid), name)
