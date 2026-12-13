"""Rebuild the checked-in Android MP3 export libraries with NDK r29."""

import argparse
import hashlib
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile


NDK_VERSION = "29.0.14206865"
LAME_SHA256 = "ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e"
ABI_TARGETS = {"arm64-v8a": "aarch64-linux-android29", "x86_64": "x86_64-linux-android29"}
HERE = Path(__file__).resolve().parent
JNILIBS = HERE.parents[1] / "app" / "src" / "main" / "jniLibs"


def build(ndk: Path, lame_archive: Path) -> None:
    if f"Pkg.Revision = {NDK_VERSION}" not in (ndk / "source.properties").read_text().splitlines():
        raise ValueError(f"Expected Android NDK {NDK_VERSION}")
    if hashlib.sha256(lame_archive.read_bytes()).hexdigest() != LAME_SHA256:
        raise ValueError("LAME 3.100 source archive checksum mismatch")

    clang_name = "clang.exe" if sys.platform == "win32" else "clang"
    clang = next(iter((ndk / "toolchains" / "llvm" / "prebuilt").glob(f"*/bin/{clang_name}")))
    with tempfile.TemporaryDirectory() as temporary:
        stage = Path(temporary)
        with tarfile.open(lame_archive) as archive:
            archive.extractall(stage, filter="data")
        lame = stage / "lame-3.100"
        sources = sorted((lame / "libmp3lame").glob("*.c")) + sorted((lame / "mpglib").glob("*.c"))
        include = lame / "include"
        for abi, target in ABI_TARGETS.items():
            output = JNILIBS / abi
            output.mkdir(parents=True, exist_ok=True)
            common = [
                clang, f"--target={target}", "-std=gnu99", "-O2", "-DNDEBUG", "-fPIC", "-shared",
                "-Wl,-z,defs", "-Wl,-z,max-page-size=16384", "-Wl,--strip-all", "-I", include,
            ]
            subprocess.run([
                *common, "-DSTDC_HEADERS", "-DHAVE_INTTYPES_H", "-DHAVE_ERRNO_H", "-DHAVE_FCNTL_H", "-DHAVE_MPGLIB",
                "-Dieee754_float32_t=float", "-Dieee754_float64_t=double",
                "-Wno-absolute-value", "-Wno-shift-negative-value", "-Wno-tautological-pointer-compare",
                "-Wl,-soname,libmp3lame.so", "-I", lame / "libmp3lame", "-I", lame / "mpglib", *sources,
                "-lm", "-o", output / "libmp3lame.so",
            ], check=True)
            subprocess.run([
                *common, "-fvisibility=hidden", "-Wl,-soname,libkaraoke_mp3.so",
                HERE / "karaoke_mp3.c", "-L", output, "-lmp3lame", "-o", output / "libkaraoke_mp3.so",
            ], check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ndk", type=Path, help=f"Android NDK {NDK_VERSION} directory")
    parser.add_argument(
        "lame_archive", nargs="?", type=Path, default=HERE / "lame-3.100.tar.gz",
        help="Unmodified LAME 3.100 source tar.gz (defaults to the checked-in archive)",
    )
    args = parser.parse_args()
    build(args.ndk.resolve(), args.lame_archive.resolve())
