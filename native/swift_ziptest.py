"""Check packed Swift JNI libraries and tracking exports using the local Android ARM64 linker."""

import argparse
import hashlib
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
from zipfile import ZIP_STORED, ZipFile

from swift_probe import OUTPUT, SOURCE, test_environment, test_program
from swift_xr import IL2CPP, PLUGINS, SYMBOLS, plugin_module

PREFIX = "lib/arm64-v8a/"
ROOT = Path(__file__).resolve().parent.parent
OFFICIAL = "948181c9aff45b1c11cd23e39229588c6f48118c5acce279f6d3440d32dc78fa"
JNI = ("JNI_OnLoad", "Java_", "PT_")
# Prefixes and counts are pinned to sparrow 5.15.4, not an assumption about other releases.
GROUPS = {
    "libswift.so": (JNI, 34),
    "libtracking.so": (JNI, 14),
    "libcontroller_service.so": (JNI, 20),
    "libAlgSwiftBodyPose.so": (("_ZN11pico_sensor",), 33),
    "libpico_controller_tracking.pxr.so": (("alg_", "Algorithm", "getAlgorithm"), 52),
}
SINGLE = {
    "libmain.so": ["JNI_OnLoad"],
    "libunity.so": ["JNI_OnLoad"],
    "libil2cpp.so": ["JNI_OnLoad", "il2cpp_init"],
    "libQnnCpu.so": ["QnnInterface_getProviders"],
    "libQnnSystem.so": ["QnnSystemInterface_getProviders"],
    OUTPUT: ["Java_dev_qph_swift_Platform_engineVersion"],
    "libopenxr_loader.so": ["xrGetInstanceProcAddr","xrCreateInstance","xrEndFrame"],
    "libqph_calibration.so": ["Java_dev_qph_swift_CalibrationActivity_runSession",
                              "Java_dev_qph_swift_DkCalibrationActivity_runSession",
                              "Java_dev_qph_swift_DkCalibrationActivity_locateHead",
                              "Java_dev_qph_swift_DkWindowHead_runSession",
                              "Java_dev_qph_swift_DkWindowHead_locateHead"],
    "libqphposes.so": ["JNI_OnLoad", "Java_dev_qph_swift_PreviewSession_acquire",
                       "Java_dev_qph_swift_PreviewSession_peekFloor",
                       "Java_dev_qph_swift_PreviewSession_release","Java_dev_qph_swift_PreviewSession_sample",
                       *SYMBOLS],
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def verify(apk, q):
    original = q / "PvrSwift.apk"
    if sha(original.read_bytes()) != OFFICIAL:
        raise ValueError("expected the original sparrow 5.15.4 Swift APK")
    with ZipFile(original) as source:
        expected = {n: sha(source.read(n)) for n in source.namelist() if n.startswith(PREFIX)
                    and n.endswith(".so")}
        expected[IL2CPP] = sha(plugin_module(source.read(IL2CPP)))
    with ZipFile(q / "xr") as aar:
        expected[PREFIX+"libopenxr_loader.so"] = sha(aar.read("jni/arm64-v8a/libopenxr_loader.so"))
    for lib in PLUGINS:
        expected[PREFIX+lib] = sha((q / lib).read_bytes())
    for line in (ROOT / "tools/pose.sha256").read_text().splitlines():
        digest, name = line.split()
        if name.endswith(".so"):
            expected[PREFIX + name] = digest
    expected[PREFIX + OUTPUT] = sha((q / OUTPUT).read_bytes())
    actual = [n for n in apk.namelist() if n.startswith(PREFIX) and n.endswith(".so")]
    if sorted(actual) != sorted(expected):
        raise ValueError("missing, duplicate, or unexpected ARM64 library")
    for name in actual:
        if apk.getinfo(name).compress_type != ZIP_STORED or sha(apk.read(name)) != expected[name]:
            raise ValueError(f"compressed or changed library {name}")
    print(f"Verified {len(actual)} uncompressed ARM64 libraries")


def exports(apk, work, library, nm):
    if library in SINGLE:
        return SINGLE[library]
    prefixes, count = GROUPS[library]
    # nm reads this temporary copy. The linker loads directly from the APK path.
    path = work / library
    path.write_bytes(apk.read(PREFIX + library))
    output = subprocess.check_output([nm, "-D", "--defined-only", path], text=True)
    path.unlink()
    names = []
    for line in output.splitlines():
        fields = line.split()
        if len(fields) == 3 and fields[1] in ("T", "W") and fields[2].startswith(prefixes):
            names.append(fields[2].split("@", 1)[0])
    if len(names) != count:
        raise ValueError(f"{library}: expected {count} exports, got {len(names)}")
    return names


def main():
    q = Path(os.getenv("QTOOLS", "/tmp/qph")).resolve()
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--apk", type=Path, default=q / "QPHTracker.apk")
    p.add_argument("--linker", type=Path, default="/system/bin/linker64")
    p.add_argument("--cc", default=os.getenv("QPH_CC", "aarch64-linux-android34-clang"))
    p.add_argument("--include", type=Path, default=os.getenv("QPH_NDK_INCLUDE"))
    p.add_argument("--nm", default=shutil.which("llvm-nm") or "aarch64-linux-gnu-nm")
    args = p.parse_args()
    apk_path = args.apk.resolve()
    env = test_environment(str(apk_path) + "!/" + PREFIX.rstrip("/"))
    with ZipFile(apk_path) as apk, tempfile.TemporaryDirectory(dir=q) as temp:
        work = Path(temp)
        verify(apk, q)
        cc = shlex.split(args.cc) + ["-std=c++17", "-O2", "-Wall", "-Wextra", "-Werror",
                                    "-nostdlib++", "-nostdinc++"]
        if args.include:
            cc += ["-isystem", args.include / "aarch64-linux-android", "-isystem", args.include]
        exe = test_program(cc + [SOURCE, "-ldl"], work)

        def run(*args_for_program):
            result = subprocess.run([args.linker, exe, *args_for_program], env=env, cwd=work,
                                    capture_output=True, text=True, timeout=20)
            if result.returncode:
                raise RuntimeError(f"{args_for_program[0]} failed ({result.returncode}): {result.stderr}")
            return result.stdout.splitlines()

        for library in (*SINGLE, *GROUPS):
            symbols = exports(apk, work, library, args.nm)
            run(library, *symbols)
            print(f"{library}: {len(symbols)} exports resolved from APK")
        values = run("present")
        if len(values) != 2 or not values[0] or values[0] != values[1]:
            raise ValueError(f"unexpected engine version results: {values!r}")
        print("pico_sensor::getVersion() =", values[0])


if __name__ == "__main__":
    main()
