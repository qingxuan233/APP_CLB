import sys, struct, zipfile, zlib, hashlib
sys.stdout.reconfigure(encoding="utf-8")
zf = zipfile.ZipFile("D:/CODE/磁力播/base.apk")
dex = zf.read("classes.dex")
magic = dex[:8]
ck = struct.unpack("<I", dex[8:12])[0]
sig = dex[12:32]
size = struct.unpack("<I", dex[32:36])[0]
hdr = struct.unpack("<I", dex[36:40])[0]
print("magic", magic, "file_size_hdr", size, "actual", len(dex))
print("checksum stored", hex(ck), "calc", hex(zlib.adler32(dex[12:]) & 0xFFFFFFFF))
print("sha1 stored", sig.hex())
print("sha1 calc  ", hashlib.sha1(dex[32:]).hexdigest())
print("endian/header_size", hex(hdr), "map_off", struct.unpack("<I", dex[52:56])[0])
# 统计与完整性
print("strings section ok:", struct.unpack("<I", dex[56:60])[0] > 0)
# 检查 dex 内是否有 3 个 MHD 实体对应的表
print("contains MHDENTITY:", b"MHDENTITY" in dex)
