"""Compile the app-local OpenXR adapter against an Android NDK, or run its native tests."""
import argparse
import os
from pathlib import Path
import re
import shlex
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent
FLAGS = ["-std=c11", "-O2", "-Wall", "-Wextra", "-Werror", "-Wformat=2"]
CUSTOM = {"xrGetInstanceProcAddr", "xrSuggestInteractionProfileBindings",
          "xrCreateInstance", "xrGetSystemProperties", "xrCreateSession",
          "xrDestroySession", "xrDestroyInstance", "xrPollEvent", "xrDestroySpace",
          "xrCreateAction", "xrDestroyAction", "xrDestroyActionSet", "xrCreateActionSpace",
          "xrCreateReferenceSpace", "xrLocateSpace", "xrLocateViews", "xrCreateSwapchain",
          "xrWaitSwapchainImage", "xrReleaseSwapchainImage", "xrDestroySwapchain", "xrEndFrame"}


def generate(out):
    # Stop at the 1.0 dispatch table. Extension calls are resolved via GIPA.
    header = (ROOT / "openxr/openxr.h").read_text()
    table = header[header.index("typedef XrResult (XRAPI_PTR *PFN_xrGetInstanceProcAddr)"):]
    table = table[:table.index("#ifndef XR_NO_PROTOTYPES")]
    rows = re.findall(r"^typedef XrResult \(XRAPI_PTR \*PFN_(xr\w+)\)\((.*)\);$", table, re.M)
    assert len(rows) == 55 and CUSTOM <= {row[0] for row in rows}
    definitions, forwards = [], []
    for name, decl in rows:
        args = [re.search(r"(\w+)(?:\[\w+\])?$", p).group(1) for p in decl.split(", ")]
        definitions.append(f"XR_SYMBOL({name})\n")
        if name not in CUSTOM:
            forwards.append(f"XrResult {name}({decl}) {{\n"
                            f"    REQUIRE({name});\n"
                            f"    return real_{name}({', '.join(args)});\n}}\n")
    (out / "symbols.inc").write_text("".join(definitions))
    (out / "forward.inc").write_text("".join(forwards))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--test", action="store_true", help="use a host compiler and a test-only loader")
    parser.add_argument("--test-gl", action="store_true", help="also render an offscreen host GLES 3 color ramp")
    parser.add_argument("--cc", help="compiler command including optional arguments")
    parser.add_argument("--include", type=Path, help="optional standalone NDK sysroot/usr/include")
    parser.add_argument("--output", type=Path, default=ROOT / "libpico_openxr_loader.so")
    args = parser.parse_args()
    if args.test_gl:
        args.test = True
    default = "cc" if args.test else "aarch64-linux-android34-clang"
    cc = shlex.split(args.cc or os.getenv("CC") or default)
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp)
        generate(out)
        opts = cc + FLAGS + ["-I", str(out), "-I", str(ROOT)]
        if args.test:
            subprocess.run(opts + ["-shared", "-fPIC", str(ROOT / "test_loader.c"),
                                   "-o", str(out / "libopenxr_loader.so")], check=True)
            subprocess.run(opts + [str(ROOT / name) for name in
                                   ("quest_xr.c", "test.c", "test_egl.c", "test_gles.c")] + [
                                   "-pthread", "-ldl", "-o", str(out / "check")], check=True)
            subprocess.run([out / "check"], check=True, env={**os.environ, "LD_LIBRARY_PATH": tmp})
            subprocess.run(opts + [str(ROOT.parent / "tests/ConnectBody.c"),
                           str(ROOT / "test_egl.c"), str(ROOT / "test_gles.c"),
                           "-pthread", "-ldl", "-o", str(out / "body")], check=True)
            subprocess.run([out / "body"], check=True, env={**os.environ, "LD_LIBRARY_PATH": tmp})
            if args.test_gl:
                subprocess.run(opts + ["-DQPH_HOST_GL", str(ROOT / "quest_xr.c"),
                               str(ROOT.parent / "tests/ConnectColor.c"), "-pthread", "-ldl",
                               "-lEGL", "-lGLESv2", "-o", str(out / "colors")], check=True)
                libraries = os.pathsep.join(filter(None, [tmp, os.getenv("LD_LIBRARY_PATH")]))
                subprocess.run([out / "colors"], check=True, timeout=30,
                               env={**os.environ, "LD_LIBRARY_PATH": libraries})
        else:
            if args.include:
                opts += ["-isystem", str(args.include / "aarch64-linux-android"),
                         "-isystem", str(args.include)]
            args.output.parent.mkdir(exist_ok=True, parents=True)
            subprocess.run(opts + ["-shared", "-fPIC", "-fstack-protector-strong",
                           "-Wl,-soname,libpico_openxr_loader.so,-z,defs,-z,relro,-z,now",
                           "-Wl,-z,max-page-size=16384", "-Wl,--strip-all",
                           str(ROOT / "quest_xr.c"), "-ldl", "-llog", "-lEGL", "-lGLESv3",
                           "-o", str(args.output)], check=True)
            print(args.output)


if __name__ == "__main__":
    main()
