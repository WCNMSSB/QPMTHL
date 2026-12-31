"""Compare Connect 10.6.6's ARM64 body pose reader with the OpenXR declarations.

Only read the APK and disassemble two functions. No tracker or vendor code runs.
The instruction locations and register assignments apply only to this library.
"""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
if __package__:
    from .connect_font import PATCHED_SHA, SERVER_SHA
    from .connect_inputs import resources
else:
    from connect_font import PATCHED_SHA, SERVER_SHA
    from connect_inputs import resources
LOOKUP = rb'xrGetInstanceProcAddr\(\s*xr_context_\.instance,\s*"(xr\w*(?:Body|MotionTracker)\w+)"'


def check_reader(server):
    with tempfile.TemporaryDirectory() as temp:
        lib = Path(temp) / "libstreaming_server.so"
        lib.write_bytes(server)
        code = subprocess.check_output([
            "aarch64-linux-gnu-objdump", "-dC", "--no-show-raw-insn",
            "--start-address=0x5a8f34", "--stop-address=0x5a9260", lib
        ], text=True)
    if "GetBodyTrackingData(" not in code or "Convert(XrBodyTrackerPosePICO" not in code:
        raise ValueError("Expected body reader and pose converter")

    def immediate(op):
        m = re.search(r"\b" + op + r", #(0x[0-9a-f]+|[0-9]+)\b", code)
        if not m:
            raise ValueError(f"Unexpected objdump output for {op}")
        return int(m[1], 0)

    # x2 and x21 point at the pose result. x25 walks the array at the
    # first three-component vector in each record. x23 indexes a *different*
    # destination array, so its loop limit divided by its step gives the count.
    if not re.search(r"mov\s+x2, sp\s+\w+:\s+mov\s+x21, sp\s+\w+:\s+blr\s+x8", code):
        raise ValueError("Unexpected input buffer for the body query")
    count = immediate(r"mov\s+w24")
    if count * immediate(r"add\s+x23, x23") != immediate(r"cmp\s+x23"):
        raise ValueError("Reader loop does not match the output count")
    stride = immediate(r"add\s+x25, x25")
    base = immediate(r"add\s+x25, x21")
    poses = [base - int(n, 0) for n in re.findall(r"sub\s+x0, x25, #(0x\w+)", code)]
    vectors = sorted(base + int(n or 0) for n in re.findall(r"ldr\s+d0, \[x25(?:, #(\d+))?\]", code))
    action = base + immediate(r"ldr\s+w8, \[x25")
    components = [int(n) for n in re.findall(r"ldr\s+d0, \[x(?:0|20), #(\d+)\]", code)]
    if ((count, stride, poses, action) != (24, 240, [8, 72], 232)
            or vectors != list(range(136, 232, 8)) or components != list(range(8, 64, 8))):
        raise ValueError("Unexpected body reader layout")
    print(f"ARM64 reader: {count} records, stride {stride} bytes, pose offsets {poses}")
    print(f"Pose double offsets {components}, vector group offsets {vectors[::3]}, uint32 at {action}")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--apk", type=Path)
    p.add_argument("--header", type=Path, default=ROOT / "native/openxr/openxr.h")
    args = p.parse_args()
    with ZipFile(args.apk or resources()) as apk:
        server = apk.read("lib/arm64-v8a/libstreaming_server.so")
    if hashlib.sha256(server).hexdigest() not in (SERVER_SHA, PATCHED_SHA):
        p.error("Expected stock or panel-font-adapted Connect 10.6.6")
    names = sorted({n.decode("ascii") for n in re.findall(LOOKUP, server)})
    if len(names) != 9 or "xrGetBodyTrackerPosePICO" not in names:
        raise ValueError("Unexpected set of body and tracker queries")
    declared = set(re.findall(r"\bPFN_(xr\w+)\b", args.header.read_text(encoding="utf-8")))
    if "xrGetInstanceProcAddr" not in declared:
        p.error("Expected an OpenXR header")
    for name in names:
        print(name, "declared" if name in declared else "absent from header")
    print(f"Matching declarations: {len(declared.intersection(names))}/{len(names)}")
    check_reader(server)


if __name__ == "__main__":
    main()
