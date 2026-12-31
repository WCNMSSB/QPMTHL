"""Compile Swift's Android XR adapters and route its one pinned Unity P/Invoke module."""
import argparse
import hashlib
import os
from pathlib import Path
import shlex
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
AAR_SHA = "c2f5268dcdc461dfc5cec16317c4cb317eb22768f5a9ef576d0db17765da0466"
IL2CPP = "lib/arm64-v8a/libil2cpp.so"
IL2CPP_SHA = "f06199e191e32f4862241b4a5a52226cad8742f017816787b3abf17c4fca41d6"
TRACKING_SHA = "34f7a416ee430c84de439f79e37630ccac9993a62aab957ac12679f0169e88a9"
MODULE = 0x160D9E0
PLUGINS = ("libqph_calibration.so", "libqphposes.so")
SYMBOLS = ("PT_GetBodyTrackingData", "PT_SetBodyTrackingMode", "PT_GetHeadTrackingData",
           "PT_GetControllerData", "getFloorHeightProp", "PT_OnReady", "PT_GetHeight",
           "PT_GetConnectTrackerCount", "PT_GetSupportedTrackingMode", "PT_GetHandStateWithParam",
           "PT_GetHandStateWithMask", "getWearMode")

def verified(data, digest):
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError("Unexpected native input")
    return data

def plugin_module(original):
    # Same-length, null-terminated library name in .rodata. No code, Unity scene,
    # asset, metadata, method name or entrypoint changed. PT_* calls other than
    # head/controllers/floor resolve directly in the stock dependency.
    verified(original, IL2CPP_SHA)
    old, new = b"libtracking\0", b"libqphposes\0"
    table = old + b"\0".join(n.encode() for n in SYMBOLS) + b"\0"
    if (len(old) != len(new) or original.count(old) != 1 or new in original or
            original[MODULE:MODULE+len(table)] != table):
        raise ValueError("Unexpected Unity native plug-in table")
    return original[:MODULE] + new + original[MODULE+len(old):]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cc", default=os.environ.get("QPH_CC", "aarch64-linux-android34-clang"))
    parser.add_argument("--include", type=Path, default=os.environ.get("QPH_NDK_INCLUDE"))
    args = parser.parse_args()
    q = Path(os.environ.get("QTOOLS", "/tmp/qph")).resolve()
    verified((q/"xr").read_bytes(), AAR_SHA)
    with tempfile.TemporaryDirectory(dir=q) as temp, ZipFile(q/"xr") as aar, ZipFile(q/"PvrSwift.apk") as apk:
        work = Path(temp)
        root = "prefab/modules/headers/include/openxr/"
        for header in ("openxr.h", "openxr_platform_defines.h"):
            if aar.read(root+header) != (ROOT/"openxr"/header).read_bytes():
                raise ValueError("OpenXR header mismatch: " + header)
        (work/"openxr_platform.h").write_bytes(aar.read(root+"openxr_platform.h"))
        (work/"libopenxr_loader.so").write_bytes(aar.read("jni/arm64-v8a/libopenxr_loader.so"))
        (work/"libtracking.so").write_bytes(verified(apk.read("lib/arm64-v8a/libtracking.so"), TRACKING_SHA))
        plugin_module(apk.read(IL2CPP))  # fail early on a different Unity build
        cc = shlex.split(args.cc) + ["-std=c11", "-O2", "-Wall", "-Wextra", "-Wformat=2", "-Werror",
              "-fvisibility=hidden", "-fstack-protector-strong", "-shared", "-fPIC", "-Wl,-z,defs,-z,relro,-z,now",
              "-Wl,-z,max-page-size=16384", "-Wl,--strip-all", "-I", ROOT/"openxr", "-I", work, "-L", work]
        if args.include:
            cc += ["-isystem", args.include/"aarch64-linux-android", "-isystem", args.include]
        for name, files, libs in [
            (PLUGINS[0], ["calibration.c","calibration_android.c","dk_window_head.c"], ["-lGLESv3","-lEGL","-ljnigraphics"]),
            (PLUGINS[1], ["preview.c","preview_xr.c","preview_android.c"], ["-Wl,--no-as-needed","-ltracking"])
        ]:
            subprocess.run(cc + [ROOT/"swift_android_xr.c", *[ROOT/f for f in files], *libs, "-lopenxr_loader",
                           "-llog", "-lm", "-ldl", "-Wl,-soname,"+name, "-o", work/name], check=True)
            (work/name).replace(q/name)
            print(q/name)

if __name__ == "__main__":
    main()
