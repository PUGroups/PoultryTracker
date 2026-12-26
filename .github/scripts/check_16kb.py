#!/usr/bin/env python3
"""
فحص شرط Google Play لصفحات الذاكرة 16 KB.
يفشل (exit 1) إذا وُجدت مكتبة أصلية 64-bit غير متوافقة، حتى لا تمر مكتبة جديدة دون أن ننتبه.

لكل ملف .so في lib/arm64-v8a و lib/x86_64 (داخل APK أو AAB):
  1) كل مقاطع PT_LOAD في ELF يجب أن تكون محاذاتها >= 16384
  2) داخل APK: إن كانت المكتبة غير مضغوطة، يجب أن تبدأ بياناتها عند مضاعف 16384
"""
import struct, sys, zipfile, os

PAGE = 16384
ABIS64 = ("arm64-v8a", "x86_64")


def elf_load_aligns(data: bytes):
    if data[:4] != b"\x7fELF":
        return None, "ليس ملف ELF"
    if data[4] != 2:                       # 32-bit: غير معني بالشرط
        return [], None
    end = "<" if data[5] == 1 else ">"
    phoff = struct.unpack_from(end + "Q", data, 0x20)[0]
    phentsize, phnum = struct.unpack_from(end + "HH", data, 0x36)
    aligns = []
    for i in range(phnum):
        off = phoff + i * phentsize
        p_type = struct.unpack_from(end + "I", data, off)[0]
        if p_type == 1:                    # PT_LOAD
            aligns.append(struct.unpack_from(end + "Q", data, off + 0x30)[0])
    return aligns, None


def data_offset(path, info):
    with open(path, "rb") as f:
        f.seek(info.header_offset)
        h = f.read(30)
        n, m = struct.unpack("<HH", h[26:30])
        return info.header_offset + 30 + n + m


def check(path):
    errors, found = [], 0
    is_apk = path.endswith(".apk")
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            name = info.filename
            if not name.endswith(".so") or not any(f"lib/{a}/" in name for a in ABIS64):
                continue
            found += 1
            aligns, err = elf_load_aligns(z.read(name))
            if err:
                errors.append(f"{name}: {err}")
                continue
            bad = [a for a in aligns if a < PAGE]
            status = "✓" if not bad else "✗"
            print(f"  {status} {name}  محاذاة LOAD: {sorted(set(aligns))}")
            if bad:
                errors.append(f"{name}: محاذاة ELF {min(bad)} أقل من 16 KB (المكتبة تحتاج نسخة محدّثة)")
            if is_apk and info.compress_type == zipfile.ZIP_STORED:
                off = data_offset(path, info)
                if off % PAGE:
                    errors.append(f"{name}: غير محاذاة داخل APK (offset {off}) — حدّث AGP إلى 8.5.1 أو أحدث")
    if not found:
        print("  لا توجد مكتبات أصلية 64-bit")
    return errors


def main():
    files = [f for f in sys.argv[1:] if os.path.exists(f)]
    if not files:
        print("لا توجد ملفات للفحص"); return 1
    all_err = []
    for f in files:
        print(f"فحص 16 KB: {f}")
        all_err += [f"{f}: {e}" for e in check(f)]
    if all_err:
        print("\n✗ فشل شرط 16 KB لـ Google Play:")
        for e in all_err:
            print("  - " + e)
            print(f"::error title=شرط 16 KB::{e}")
        return 1
    print("\n✓ كل الملفات تستوفي شرط 16 KB")
    return 0


if __name__ == "__main__":
    sys.exit(main())
