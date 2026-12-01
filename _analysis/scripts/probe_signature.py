import sys, hashlib, struct, zipfile
sys.stdout.reconfigure(encoding="utf-8")
from loguru import logger
logger.remove(); logger.add(sys.stderr, level="ERROR")
from androguard.core.apk import APK

a = APK("D:/CODE/磁力播/base.apk")
for c in a.get_certificates():
    print("SUBJECT:", c.subject)
    print("ISSUER:", c.issuer)
    print("SERIAL:", c.serial_number)
    print("SHA256:", c.sha256.hex() if hasattr(c, "sha256") else "n/a")
    print("SHA1:", c.sha1_fingerprint if hasattr(c, "sha1_fingerprint") else "n/a")
    print("NOT_BEFORE:", c.not_valid_before if hasattr(c, "not_valid_before") else "")
    print("NOT_AFTER:", c.not_valid_after if hasattr(c, "not_valid_after") else "")
print("SIG_NAMES:", a.get_signature_names())
print("V2:", a.is_signed_v2(), "V3:", a.is_signed_v3())

zf = zipfile.ZipFile("D:/CODE/磁力播/base.apk")
dex = zf.read("classes.dex")
print("dex bytes", len(dex))
magic = dex[:8]
print("magic", magic)
ck = struct.unpack("<I", dex[8:12])[0]
sig = struct.unpack("<I", dex[12:16])[0]
print("header checksum stored", hex(ck), "signature stored", hex(sig))
data = dex[32:]
calc_ck = 0
import zlib
print("calc checksum", hex(zlib.adler32(data) & 0xFFFFFFFF))
