"""Resolve the Connect entry points from its APK with the local Android arm64 linker."""
import argparse
import sys
import zipfile
import os
from pathlib import Path
import shlex
import subprocess
import tempfile
from swift_probe import SOURCE, test_environment, test_program
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from tools import connect_font

LIBRARIES = {
    "libopenxr_loader.so": ("xrGetInstanceProcAddr", "xrCreateInstance", "xrEndFrame"),
    "libpico_openxr_loader.so": ("xrGetInstanceProcAddr", "xrCreateInstance", "xrEndFrame"),
    "libpico_connect_hmd.so": (
        "JNI_OnLoad", "Java_com_picoxr_streaming_picoconnecthmd_PssConnectHandler_nativeStartDisplay"),
    "libstreaming_server.so": (
        "JNI_OnLoad", "Java_com_google_androidgamesdk_GameActivity_initializeNativeCode",
        "Java_com_picoxr_streaming_deviceservice_StreamingDeviceService_nativeInitServer",
        "Java_com_picoxr_streaming_deviceservice_StreamingDeviceService_nativeCreateBinder",
        "Java_com_picoxr_streaming_deviceservice_StreamingDeviceService_nativeReleaseServer"),
}

def check_projection(args, work):
    """Run the same mock calls against the signed APK's actual Android adapter."""
    native = ROOT / "native"
    cc = shlex.split(args.cc) + ["-std=c11", "-O2", "-Wall", "-Wextra", "-Werror", "-I", native]
    if args.include:
        cc += ["-isystem", args.include / "aarch64-linux-android", "-isystem", args.include]
    adapter = "libpico_openxr_loader.so"
    with zipfile.ZipFile(args.apk) as apk:
        (work / adapter).write_bytes(apk.read("lib/arm64-v8a/" + adapter))
    subprocess.run(cc + ["-shared", "-fPIC", native / "test_loader.c",
                         "-Wl,-soname,libopenxr_loader.so", "-o", work / "libopenxr_loader.so"], check=True)
    # Confine the two test graphics libraries to this process. The separate
    # direct APK load above uses Android's own EGL and GLES dependencies.
    for lib, src, deps in (("EGL", "test_egl.c", []), ("GLESv3", "test_gles.c", ["-lEGL"])):
        name = f"lib{lib}.so"
        subprocess.run(cc + ["-shared", "-fPIC", native / src, "-L", work, *deps,
                             "-Wl,-soname," + name, "-o", work / name], check=True)
    exe = test_program(cc + [native / "test.c", "-L", work, "-lpico_openxr_loader",
                             "-lEGL", "-lGLESv3", "-ldl"], work)
    result = subprocess.run([args.linker, exe], env=test_environment(work), cwd=work,
                            capture_output=True, text=True, timeout=30)
    if result.returncode or any(token not in result.stdout for token in (
            "PASS stereo pitch", "PASS video sRGB", "PASS Touch grip position")):
        raise RuntimeError(f"Packaged stereo adapter failed ({result.returncode}) {result.stderr}")
    print("Android ARM64 adapter from signed APK:", result.stdout.strip())
    cpp = ["-std=c++17" if item == "-std=c11" else item for item in cc]
    body = test_program(cpp + ["-nostdlib++", "-nostdinc++", ROOT / "tests/ConnectBodyJNI.cpp",
                              "-ldl"], work)
    result = subprocess.run([args.linker,body],env=test_environment(work),cwd=work,
                            capture_output=True,text=True,timeout=20)
    if result.returncode or "PASS packaged ARM64 JNI" not in result.stdout:
        raise RuntimeError(f"Packaged body-state JNI failed ({result.returncode}) {result.stderr}")
    print(result.stdout.strip())


def main():
    q=Path(os.getenv("QTOOLS","/tmp/qph")).resolve()
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk",type=Path,default=q/"QPHConnect.apk")
    parser.add_argument("--font",type=Path,help="check the module's original VR panel font and icon merge")
    parser.add_argument("--linker",type=Path,default="/system/bin/linker64")
    parser.add_argument("--cc",default=os.getenv("QPH_CC","aarch64-linux-android34-clang"))
    parser.add_argument("--include",type=Path,default=os.getenv("QPH_NDK_INCLUDE"))
    args=parser.parse_args()
    env=test_environment(str(args.apk.resolve())+"!/lib/arm64-v8a")
    with tempfile.TemporaryDirectory(dir=q) as tmp:
        work=Path(tmp)
        cc=shlex.split(args.cc)+["-std=c++17","-O2","-Wall","-Wextra","-Werror","-nostdlib++","-nostdinc++"]
        if args.include:
            cc+=["-isystem",args.include/"aarch64-linux-android","-isystem",args.include]
        exe=test_program(cc+[SOURCE,"-ldl"],work)
        for name,entries in LIBRARIES.items():
            result=subprocess.run([args.linker,exe,name,*entries],env=env,cwd=work,
                                  capture_output=True,text=True,timeout=20)
            if result.returncode:
                raise RuntimeError(f"{name} failed ({result.returncode}) {result.stderr}")
            print(f"{name} loaded directly from Connect APK, {len(entries)} entry points resolved")

        if args.font:
            panel = args.font.resolve()
            connect_font.checked(panel.read_bytes(), connect_font.FONT_SHA, panel.name)
            with zipfile.ZipFile(args.apk) as apk:
                connect_font.checked(apk.read(connect_font.SERVER), connect_font.PATCHED_SHA, connect_font.SERVER)
                icons = work / "fa.ttf"
                icons.write_bytes(connect_font.checked(apk.read(connect_font.ICON), connect_font.ICON_SHA, connect_font.ICON))
            test = test_program(cc + [ROOT / "tests/ConnectPanel.cpp", "-ldl"], work)
            result = subprocess.run([args.linker, test, panel, icons], env=env, cwd=work,
                                    capture_output=True, text=True, timeout=45)
            if result.returncode:
                raise RuntimeError(f"Connect panel failed ({result.returncode}) {result.stderr}")
            print(result.stdout.strip())
        check_projection(args, work)

if __name__=="__main__":main()
