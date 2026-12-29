"""Check every 64-bit Android library in a universal APK for 16 KiB page support."""

import argparse
import struct
from zipfile import ZIP_STORED, ZipFile

PAGE = 16 * 1024
ABIS = {"arm64-v8a", "x86_64"}


def check_elf(stream):
    header = stream.read(64)
    if header[:6] != b"\x7fELF\x02\x01":
        raise ValueError("expected a little-endian 64-bit ELF")
    table = struct.unpack_from("<Q", header, 32)[0]
    stride, count = struct.unpack_from("<HH", header, 54)
    loads = 0
    for index in range(count):
        stream.seek(table + index * stride)
        kind, _, offset, address, _, _, _, alignment = struct.unpack("<II6Q", stream.read(56))
        if kind == 1:  # PT_LOAD
            loads += 1
            if alignment < PAGE or (address - offset) % PAGE:
                raise ValueError(f"LOAD {index} has alignment {alignment}, offset {offset}, address {address}")
    if not loads:
        raise ValueError("missing LOAD segments")


def check_apk(path):
    errors = []
    counts = dict.fromkeys(ABIS, 0)
    with ZipFile(path) as apk, open(path, "rb") as raw:
        for entry in apk.infolist():
            parts = entry.filename.split("/")
            if len(parts) != 3 or parts[0] != "lib" or parts[1] not in ABIS or not parts[2].endswith(".so"):
                continue
            counts[parts[1]] += 1
            raw.seek(entry.header_offset + 26)
            name_size, extra_size = struct.unpack("<HH", raw.read(4))
            start = raw.tell() + name_size + extra_size
            if entry.compress_type != ZIP_STORED or start % PAGE:
                errors.append(f"{entry.filename} is compressed or misaligned at ZIP offset {start}")
            with apk.open(entry) as stream:
                try:
                    check_elf(stream)
                except (ValueError, struct.error) as error:
                    errors.append(f"{entry.filename} {error}")
    for abi, count in sorted(counts.items()):
        print(f"Checked {count} libraries for {abi}")
        if not count:
            errors.append(f"Missing libraries for {abi}")
    if errors:
        raise SystemExit("\n".join(errors))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    check_apk(parser.parse_args().apk)
