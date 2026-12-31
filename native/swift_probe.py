"""Build the official Swift engine version probe. --test uses an Android arm64 linker locally."""

import argparse
import hashlib
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

SOURCE = Path(__file__).resolve().with_suffix(".cpp")
OUTPUT = "libqph_swift_probe.so"
CPP = "libc++_shared.so"
CPP_SHA = "bfe1ae3fde382d2f8ba84b15ac2ba43d78985f92aff28ae53ae6229826ba8284"
POSE = {
    "libAlgSwiftBodyPose.so": "9ccb562cbdf3a64e86ad51a1cd0ccc7d025f0b692fd2eb7675a382f6b342fb8d",
    "libSNPE.so": "8f6622b217aa7166add13631225b0ea685a6a8edf00c0b43c9a3a8873b6a3fd8",
    "libbytenn.so": "7110ffb610616d6fca8ae53c8329c4bf3d96b0b6e778c581b57407087e9aae8a",
}


def test_program(cc, work):
    exe = work / "probe-test"
    subprocess.run(cc + ["-DQPH_PROBE_TEST", "-fPIE", "-pie", "-o", exe], check=True)
    return exe


def test_environment(libraries):
    # This Android host's standalone linker cannot see its generated linkerconfig.
    # Supply stock framework dependencies only to this local test subprocess.
    paths = [str(libraries), "/apex/com.android.tethering/lib64", "/apex/com.android.i18n/lib64",
             "/system/lib64", "/system/system_ext/lib64", "/system/product/lib64"]
    return {**os.environ, "LD_LIBRARY_PATH": os.pathsep.join(paths)}


def test(cc, work, pose, linker):
    exe = test_program(cc, work)
    env = {**os.environ, "LD_LIBRARY_PATH": str(work)}
    subprocess.run([linker, exe, "missing"], check=True, env=env, timeout=15)
    print("Missing engine returned null", flush=True)
    for name, sha in POSE.items():
        data = (pose / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != sha:
            raise ValueError(f"expected official sparrow 5.15.4 {name}")
        (work / name).write_bytes(data)
    result = subprocess.run([linker, exe, "present"], check=True, env=test_environment(work), timeout=30,
                            stdout=subprocess.PIPE, text=True)
    values = result.stdout.splitlines()
    if len(values) != 2 or not values[0] or values[0] != values[1]:
        raise ValueError(f"inconsistent version results: {values!r}")
    print("pico_sensor::getVersion() =", values[0])


def main():
    q = Path(os.getenv("QTOOLS", "/tmp/qph")).resolve()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--test", action="store_true", help="check missing and present engine in separate processes")
    parser.add_argument("--pose", type=Path, default=q / "pose")
    parser.add_argument("--linker", type=Path, default="/system/bin/linker64")
    parser.add_argument("--cc", default=os.getenv("QPH_CC", "aarch64-linux-android34-clang"))
    parser.add_argument("--include", type=Path, default=os.getenv("QPH_NDK_INCLUDE"))
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(dir=q) as tmp:
        work = Path(tmp)
        with ZipFile(q / "PvrSwift.apk") as apk:
            runtime = apk.read("lib/arm64-v8a/" + CPP)
        if hashlib.sha256(runtime).hexdigest() != CPP_SHA:
            raise ValueError("expected libc++_shared.so from PvrSwift 2.0.5")
        (work / CPP).write_bytes(runtime)
        cc = shlex.split(args.cc) + ["-std=c++17", "-O2", "-Wall", "-Wextra", "-Werror",
                                    "-Wformat=2", "-fvisibility=hidden", "-fvisibility-inlines-hidden",
                                    "-fstack-protector-strong", "-Wl,-z,defs,-z,relro,-z,now",
                                    "-Wl,-z,max-page-size=16384", "-Wl,--strip-all", "-nostdlib++"]
        if args.include:
            # The C++ wrappers for stddef.h and other headers must precede Clang's resource headers.
            cc += ["-nostdinc++", "-I", args.include / "c++/v1", "-isystem",
                   args.include / "aarch64-linux-android", "-isystem", args.include]
        cc += [SOURCE, "-ldl", "-llog", "-L", work, "-lc++_shared"]
        subprocess.run(cc + ["-shared", "-fPIC", "-Wl,-soname," + OUTPUT,
                             "-o", work / OUTPUT], check=True)
        if args.test:
            test(cc, work, args.pose.resolve(), args.linker)
        shutil.move(work / OUTPUT, q / OUTPUT)
    print(q / OUTPUT)


if __name__ == "__main__":
    main()
