#!/usr/bin/env python3
"""Run JNI startup and shared-display cleanup checks with Android ARM64 test substitutes."""
import argparse
import hashlib
import os
from pathlib import Path
import shlex
import subprocess
import tempfile
from zipfile import ZipFile

from swift_xr import AAR_SHA

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cc", default=os.environ.get("QPH_CC", "aarch64-linux-android34-clang"))
    parser.add_argument("--include", type=Path, default=os.environ.get("QPH_NDK_INCLUDE"))
    parser.add_argument("--linker", type=Path, default=Path("/system/bin/linker64"))
    args = parser.parse_args()
    q = Path(os.environ.get("QTOOLS", "/tmp/qph"))
    if hashlib.sha256((q / "xr").read_bytes()).hexdigest() != AAR_SHA:
        raise ValueError("Unexpected OpenXR headers archive")
    with tempfile.TemporaryDirectory(prefix="qph-calibration-android-") as name:
        work = Path(name)
        with ZipFile(q / "xr") as aar:
            (work / "openxr_platform.h").write_bytes(
                aar.read("prefab/modules/headers/include/openxr/openxr_platform.h"))
        includes = []
        if args.include:
            includes = ["-isystem", args.include / "aarch64-linux-android", "-isystem", args.include]
        for name in ("CalibrationAndroid", "DkWindowHead"):
            exe = work / name
            subprocess.run(shlex.split(args.cc) + ["-std=c11", "-O2", "-ffunction-sections",
                "-fdata-sections", "-Wall", "-Wextra", "-Werror", "-UNDEBUG", *includes,
                "-I", ROOT / "native", "-I", ROOT / "native/openxr", "-I", work,
                ROOT / "tests" / (name + ".c"), "-Wl,--gc-sections", "-lm", "-o", exe],
                check=True, timeout=60)
            subprocess.run([args.linker, exe], check=True, timeout=20)


if __name__ == "__main__":
    main()
