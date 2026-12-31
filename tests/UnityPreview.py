"""Cross-check the C adapter's synthetic output with the pinned app's AArch64 math.

Only runs small, non-calling arithmetic blocks. No game engine, service or headset.
"""
import hashlib
from pathlib import Path
import struct
import subprocess
import sys
from zipfile import ZipFile

import unicorn as uc
from unicorn import arm64_const as arm

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "native"))
from swift_verify import SWIFT_SHA, IL2CPP


def metadata(meta, unity):
    # IL2CPP metadata 29. Read the native size column, not managed object size.
    def table(n):
        return struct.unpack_from("<II", meta, 8 + n * 8)

    def name(offset):
        start = table(2)[0] + offset
        return meta[start:meta.index(b"\0", start)].decode()

    def fields(index, label, expected, native_size):
        record = struct.unpack_from("<7iI8i8H2I", meta, table(19)[0] + index * 88)
        assert (name(record[0]), name(record[1])) == (label, "")
        start = table(11)[0] + record[8] * 12
        actual = [name(struct.unpack_from("<I", meta, start + j * 12)[0]) for j in range(record[18])]
        assert actual == expected.split()
        # The pointer table is in the second LOAD (0x1000 displacement).
        # The pointed-to size records reside in the identity-mapped first LOAD.
        pointer, = struct.unpack_from("<Q", unity, 0x1e0a058 - 0x1000 + index * 8)
        assert pointer < 0x1cb24b4 and struct.unpack_from("<I", unity, pointer + 4)[0] == native_size

    assert struct.unpack_from("<II", meta) == (0xfab11baf, 29)
    assert table(19)[1] == 6608 * 88
    fields(4875, "SixDof", "timestamp x y z rw rx ry rz type confidence error plane_height "
           "plane_status relocation_status reserved", 112)
    fields(4877, "AlgoResult", "pose relocation_pose vx vy vz ax ay az wx wy wz w_ax w_ay w_az reserved", 368)
    method = struct.unpack_from("<5iI4H", meta, table(5)[0] + 33489 * 32)
    assert name(method[0]) == "PT_GetControllerData" and method[9] == 4
    params = table(10)[0] + method[3] * 12
    assert [name(struct.unpack_from("<I", meta, params + 12 * i)[0]) for i in range(4)] == [
        "gLeft", "gRight", "left", "right"]


def transforms(unity, tracking, fixture):
    assert len(fixture) == 8 + 112 + 4 * 368
    floor, = struct.unpack_from("<d", fixture)
    assert floor == -1.5
    m = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
    storage = 0x2200000
    m.mem_map(storage, 0x4000)
    m.reg_write(arm.UC_ARM64_REG_SP, storage + 0x3000)
    for image, start, length in [(tracking, 0xe000, 0x2000), (unity, 0xa90000, 4096), (unity, 0x160d000, 4096)]:
        m.mem_map(start, length)
        m.mem_write(start, image[start:start+length])

    def block(begin, end):
        m.emu_start(begin, end, count=64)
        assert m.reg_read(arm.UC_ARM64_REG_PC) == end

    def coord(address, n=1):
        return struct.unpack("<" + "d" * n, m.mem_read(address, 8 * n))

    def floor_reg():
        m.reg_write(arm.UC_ARM64_REG_D0, struct.unpack("<Q", struct.pack("<d", floor))[0])

    # Compare the application library's head & four controller Y corrections
    # with the corresponding outputs of native/preview.c in SwiftPreview.c.
    for i, (reg, initial, begin, end) in enumerate([
            (19, .25, 0xecec, 0xecf8),
            (23, -625., 0xf1b8, 0xf1f0), (21, -125., 0xf208, 0xf240),
            (20, -625., 0xf258, 0xf290), (19, -125., 0xf2a8, 0xf2d4)]):
        floor_reg()
        m.reg_write(arm.UC_ARM64_REG_X0 + reg, storage)
        m.mem_write(storage + 16, struct.pack("<d", initial))
        block(begin, end)
        off = 8 if i == 0 else 8 + 112 + (i - 1) * 368
        assert coord(storage + 16) == struct.unpack_from("<d", fixture, off + 16)

    # SwiftDeviceInputReader.OnUpdateDevicePose after P/Invoke marshals ref args.
    # Copy only the common timestamp/pose prefix into each managed field.
    m.reg_write(arm.UC_ARM64_REG_X19, storage)
    m.mem_write(storage + 0x20, fixture[8:8+64])
    m.reg_write(arm.UC_ARM64_REG_W0, 0)
    block(0xa9055c, 0xa9058c)
    assert coord(storage + 0x28, 7) == (.125, 1.75, .75, .5, .5, -.5, -.5)
    for i, target in enumerate((0x80, 0x1a8, 0x2d0, 0x3f8)):
        offset = 8 + 112 + i * 368
        m.mem_write(storage + target, fixture[offset:offset+64])
    block(0xa90764, 0xa907c0)
    assert coord(storage + 0x2d8, 3) == (-.25, .875, .375)
    assert coord(storage + 0x400, 3) == (.375, 1.375, .5)
    assert bytes(m.mem_read(storage + 17, 2)) == b"\1\1"
    # The body path consumes the raw floor scalar directly in metres.
    m.reg_write(arm.UC_ARM64_REG_X21, storage)
    m.mem_write(storage + 56, struct.pack("<d", -1.375))
    block(0xa90254, 0xa90258)
    floor_reg()
    block(0xa9025c, 0xa90264)
    assert coord(storage + 56) == (.125,)


def main(apk, driver):
    assert hashlib.sha256(Path(apk).read_bytes()).hexdigest() == SWIFT_SHA
    with ZipFile(apk) as stock:
        unity = stock.read(IL2CPP)
        metadata(stock.read("assets/bin/Data/Managed/Metadata/global-metadata.dat"), unity)
        transforms(unity, stock.read("lib/arm64-v8a/libtracking.so"),
                   subprocess.check_output([driver, "--unity"], timeout=10))
    print("PASS PvrSwift IL2CPP native sizes, field order, original floor, head and controller transforms")


if __name__ == "__main__":
    main(*sys.argv[1:])
