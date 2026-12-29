#!/usr/bin/env python3
"""Fetch pinned mpvlib AARs and verify their provenance and APK/AAB native contents."""
from __future__ import annotations

import argparse
import hashlib
import json
import struct
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "native-artifacts.json"
LIBS = ROOT / "app" / "libs"
ABI_DIRS = {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"}
# Every mpvlib AAR ships these two. FFmpeg is split libraries in the standard and no-Vulkan AARs and
# one libffmpeg.so in FongMi; every library an AAR ships is compared against the final package.
REQUIRED_NATIVE = {"libmpv.so", "libplayer.so"}
FFMPEG_NATIVE = {"libavcodec.so", "libffmpeg.so"}
# Other dependencies ship libc++_shared.so too and Gradle packages the first one it finds.
UNPINNED_NATIVE = {"libc++_shared.so"}
PT_LOAD = 1
SHT_DYNAMIC = 6
SHF_ALLOC = 0x2


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _elf_layout(data: bytes) -> tuple[bool, int, list[tuple[int, int]]] | None:
    """Return (is64, header size, section-table fields to ignore) for a little-endian ELF, else None."""
    if len(data) < 0x40 or data[:4] != b"\x7fELF" or data[5] != 1 or data[4] not in (1, 2):
        return None
    if data[4] == 2:
        return True, 0x40, [(0x28, 8), (0x3C, 4)]  # e_shoff; e_shnum + e_shstrndx
    return False, 0x34, [(0x20, 4), (0x30, 4)]


def _section_headers(data: bytes, is64: bool) -> list[bytes]:
    """Raw section header entries; empty when the table is absent or does not fit in the file."""
    if is64:
        (offset,) = struct.unpack_from("<Q", data, 0x28)
        size, count = struct.unpack_from("<HH", data, 0x3A)
    else:
        (offset,) = struct.unpack_from("<I", data, 0x20)
        size, count = struct.unpack_from("<HH", data, 0x2E)
    table = data[offset:offset + size * count]
    if offset == 0 or size < (0x40 if is64 else 0x28) or len(table) != size * count:
        return []
    return [table[index * size:(index + 1) * size] for index in range(count)]


def load_image_digest(data: bytes) -> bytes | None:
    """SHA-256 of everything Android's linker uses from a library, or None when data is not an ELF.

    mpvlib AARs ship libraries with debug sections and the Android Gradle Plugin strips them while
    packaging, so a packaged library is not byte-identical to the pinned one. Stripping leaves these
    parts alone, and they are what gets hashed:

    - the ELF header, with its three section-table fields zeroed because stripping rewrites them;
    - the program header table and the bytes of every PT_LOAD segment (the mapped code and data);
    - the section headers the linker reads: bionic takes the DT_NEEDED string table from the
      SHT_DYNAMIC header's link, so every allocated or dynamic section header is hashed with its
      index. Only the name offset is left out, because the name table is rewritten.
    """
    layout = _elf_layout(data)
    if layout is None:
        return None
    is64, header_size, ignored = layout
    try:
        if is64:
            (ph_offset,) = struct.unpack_from("<Q", data, 0x20)
            ph_size, ph_count = struct.unpack_from("<HH", data, 0x36)
        else:
            (ph_offset,) = struct.unpack_from("<I", data, 0x1C)
            ph_size, ph_count = struct.unpack_from("<HH", data, 0x2A)
        table = data[ph_offset:ph_offset + ph_size * ph_count]
        if ph_count == 0 or len(table) != ph_size * ph_count:
            return None
        digest = hashlib.sha256(table)
        loaded = 0
        for index in range(ph_count):
            entry = table[index * ph_size:(index + 1) * ph_size]
            if struct.unpack_from("<I", entry, 0)[0] != PT_LOAD:
                continue
            if is64:
                offset, file_size = struct.unpack_from("<Q", entry, 0x08)[0], struct.unpack_from("<Q", entry, 0x20)[0]
            else:
                offset, file_size = struct.unpack_from("<I", entry, 0x04)[0], struct.unpack_from("<I", entry, 0x10)[0]
            segment = bytearray(data[offset:offset + file_size])
            if len(segment) != file_size:
                return None
            for field_offset, field_size in ignored:
                if offset <= field_offset and field_offset + field_size <= offset + file_size:
                    segment[field_offset - offset:field_offset - offset + field_size] = bytes(field_size)
            digest.update(segment)
            loaded += 1
        header = bytearray(data[:header_size])
        for field_offset, field_size in ignored:
            header[field_offset:field_offset + field_size] = bytes(field_size)
        digest.update(header)
        for index, section in enumerate(_section_headers(data, is64)):
            section_type, flags = struct.unpack_from("<IQ" if is64 else "<II", section, 4)
            if section_type == SHT_DYNAMIC or flags & SHF_ALLOC:
                digest.update(struct.pack("<I", index) + section[4:])
        return digest.digest() if loaded else None
    except struct.error:
        return None


def has_debug_info(data: bytes) -> bool:
    """True when an ELF still carries DWARF debug sections, which a packaged library must not."""
    layout = _elf_layout(data)
    if layout is None:
        return False
    is64 = layout[0]
    try:
        sections = _section_headers(data, is64)
        (names_index,) = struct.unpack_from("<H", data, 0x3E if is64 else 0x32)
        if names_index >= len(sections):
            return False
        offset, size = struct.unpack_from("<QQ" if is64 else "<II", sections[names_index], 0x18 if is64 else 0x10)
    except struct.error:
        return False
    return b"\0.debug_info\0" in data[offset:offset + size]


def same_native_code(package_bytes: bytes, aar_bytes: bytes) -> bool:
    if package_bytes == aar_bytes:
        return True
    package_digest = load_image_digest(package_bytes)
    return package_digest is not None and package_digest == load_image_digest(aar_bytes)


def aar_libraries(names: set[str], abi: str) -> set[str]:
    prefix = f"jni/{abi}/"
    return {name[len(prefix):] for name in names if name.startswith(prefix) and name.endswith(".so")}


def load_manifest() -> dict:
    data = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if data.get("schema_version") != 1 or set(data.get("artifacts", {})) != {"standard", "noVulkan", "fongmi"}:
        raise SystemExit("native-artifacts.json has an unsupported or incomplete schema")
    return data


def fetch_artifacts(manifest: dict) -> None:
    LIBS.mkdir(parents=True, exist_ok=True)
    for flavor, spec in manifest["artifacts"].items():
        destination = LIBS / spec["file"]
        with tempfile.NamedTemporaryFile(dir=LIBS, delete=False) as temp:
            temporary = Path(temp.name)
        try:
            print(f"Fetching pinned {flavor} artifact {spec['download']}")
            urllib.request.urlretrieve(spec["download"], temporary)
            actual = sha256(temporary)
            if actual != spec["sha256"]:
                raise SystemExit(f"SHA-256 mismatch for {flavor}: expected {spec['sha256']}, got {actual}")
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)


def verify_aars(manifest: dict) -> None:
    for flavor, spec in manifest["artifacts"].items():
        path = LIBS / spec["file"]
        if not path.is_file():
            raise SystemExit(f"Missing {path}; run tools/verify_native_artifacts.py --download")
        actual = sha256(path)
        if actual != spec["sha256"]:
            raise SystemExit(f"AAR checksum mismatch for {flavor}: expected {spec['sha256']}, got {actual}")
        with zipfile.ZipFile(path) as aar:
            names = set(aar.namelist())
            actual_abis = {name.split("/")[1] for name in names if name.startswith("jni/") and name.count("/") == 2}
            if actual_abis != ABI_DIRS:
                raise SystemExit(f"{flavor} AAR ABI set {sorted(actual_abis)} != {sorted(ABI_DIRS)}")
            expected_libraries = aar_libraries(names, "arm64-v8a")
            for abi in ABI_DIRS:
                libraries = aar_libraries(names, abi)
                for library in REQUIRED_NATIVE:
                    if library not in libraries:
                        raise SystemExit(f"{flavor} AAR is missing jni/{abi}/{library}")
                if not libraries & FFMPEG_NATIVE:
                    raise SystemExit(f"{flavor} AAR has no FFmpeg library in jni/{abi}")
                if libraries != expected_libraries:
                    raise SystemExit(f"{flavor} AAR ships different libraries for {abi} than for arm64-v8a")
        print(f"PASS AAR {flavor}: {spec['artifact_revision']} {actual}")


def expected_flavor(package_path: Path) -> str:
    name = package_path.name.lower()
    # The Google Play flavor is built on the FongMi mpvlib; F-Droid uses the standard one.
    if "fongmi" in name or "playstore" in name:
        return "fongmi"
    if "novulkan" in name or "no-vulkan" in name:
        return "noVulkan"
    return "standard"


def verify_native_package(manifest: dict, package_path: Path, is_bundle: bool) -> None:
    if not package_path.is_file():
        raise SystemExit(f"Missing {'AAB' if is_bundle else 'APK'}: {package_path}")
    flavor = expected_flavor(package_path)
    if is_bundle and "playstore" not in package_path.name.lower():
        raise SystemExit(f"{package_path}: only the playstore flavor is published as an AAB")
    spec = manifest["artifacts"][flavor]
    module_prefix = "base/" if is_bundle else ""
    lib_root = f"{module_prefix}lib/"
    metadata_name = f"{module_prefix}assets/native-build-metadata.properties"

    with zipfile.ZipFile(package_path) as package:
        names = set(package.namelist())
        if metadata_name not in names:
            raise SystemExit(f"{package_path}: missing {metadata_name}")
        metadata = package.read(metadata_name).decode("utf-8")
        required_metadata = {
            "artifact_revision": spec["artifact_revision"],
            "source_revision": spec["source_revision"],
            "mpv_revision": spec["mpv_revision"],
            "ffmpeg_revision": spec["ffmpeg_revision"],
            "yt_dlp_revision": spec["yt_dlp_revision"],
            "quickjs_revision": spec["quickjs_revision"],
        }
        for key, value in required_metadata.items():
            if f"{flavor}.{key}={value}" not in metadata:
                raise SystemExit(f"{package_path}: metadata does not prove {flavor}.{key}={value}")

        abi_index = 2 if is_bundle else 1
        minimum_slashes = 3 if is_bundle else 2
        package_abis = {
            name.split("/")[abi_index]
            for name in names
            if name.startswith(lib_root) and name.endswith(".so") and name.count("/") >= minimum_slashes
        }
        if is_bundle and package_abis != ABI_DIRS:
            raise SystemExit(f"{package_path}: AAB ABI set {sorted(package_abis)} != {sorted(ABI_DIRS)}")
        if not package_abis or not package_abis <= ABI_DIRS:
            raise SystemExit(f"{package_path}: unexpected native ABI entries {sorted(package_abis)}")

        aar_path = LIBS / spec["file"]
        with zipfile.ZipFile(aar_path) as aar:
            aar_names = set(aar.namelist())
            for abi in package_abis:
                libraries = aar_libraries(aar_names, abi) - UNPINNED_NATIVE
                if not REQUIRED_NATIVE <= libraries:
                    raise SystemExit(f"{spec['file']}: missing required libraries for {abi}")
                for library in sorted(libraries):
                    package_name = f"{lib_root}{abi}/{library}"
                    if package_name not in names:
                        raise SystemExit(f"{package_path}: missing {package_name}")
                    package_bytes = package.read(package_name)
                    if not same_native_code(package_bytes, aar.read(f"jni/{abi}/{library}")):
                        raise SystemExit(f"{package_path}: {abi}/{library} differs from pinned {spec['file']}")
                    if has_debug_info(package_bytes):
                        raise SystemExit(
                            f"{package_path}: {abi}/{library} still has debug sections; "
                            "build with the pinned NDK so Gradle strips native libraries"
                        )

    kind = "AAB" if is_bundle else "APK"
    print(f"PASS {kind} {package_path}: {flavor} {spec['artifact_revision']} ABIs={','.join(sorted(package_abis))}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--download", action="store_true", help="download exact manifest artifacts")
    parser.add_argument("--apk", action="append", type=Path, help="verify a final APK; may be repeated")
    parser.add_argument("--aab", action="append", type=Path, help="verify a Google Play App Bundle; may be repeated")
    args = parser.parse_args()
    manifest = load_manifest()
    if args.download:
        fetch_artifacts(manifest)
    verify_aars(manifest)
    for apk in args.apk or []:
        verify_native_package(manifest, apk if apk.is_absolute() else ROOT / apk, is_bundle=False)
    for aab in args.aab or []:
        verify_native_package(manifest, aab if aab.is_absolute() else ROOT / aab, is_bundle=True)


if __name__ == "__main__":
    try:
        main()
    except (OSError, urllib.error.URLError, zipfile.BadZipFile) as error:
        print(f"native artifact verification failed: {error}", file=sys.stderr)
        sys.exit(1)
