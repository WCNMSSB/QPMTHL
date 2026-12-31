"""Execute stock V2 discovery/pairing host calls with a substituted MCU transport.

The local, digest-pinned Sparrow Station library supplies all command packing,
checksums, argument conversion and error branches. No radio, Binder service or
device is accessed. Synthetic MCU replies do not demonstrate real pairing.
"""
import argparse
import hashlib
from pathlib import Path
import struct

import unicorn as uc
from unicorn import arm64_const as reg

DIGEST = "44d135d0057e1e6ca1d8a304e757ecf7834be4a53a05d56b05424ab6a969d8df"
DATA = 0x1000000
OWNER, MCU, RESULT, STATUS = DATA + 0x1000, DATA + 0x5000, DATA + 0x5100, DATA + 0x5200
STACK, STOP = DATA + 0xf000, DATA + 0xff00
METHODS = {"discovery": (0x743ac, 0x2c, 0x4a, 8142),
           "pairing": (0x74514, 2, 8, 8010)}


class StationHost:
    def __init__(self, library):
        raw = library.read_bytes()
        if hashlib.sha256(raw).hexdigest() != DIGEST:
            raise ValueError("Expected Sparrow b8046 libstationopticsservice.so")
        self.cpu = cpu = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
        cpu.mem_map(0, 0xe9000)
        # All exercised code and the checksum table have identical file/VA offsets.
        cpu.mem_write(0, raw[:0xe4b58])
        cpu.mem_map(DATA, 0x10000)
        cpu.reg_write(reg.UC_ARM64_REG_TPIDR_EL0, DATA)
        for pc in (0xd7028, 0xd7400, 0xd6ed8, 0xd8450, 0xd6908, 0xd73a0, 0xd7f88):
            cpu.hook_add(uc.UC_HOOK_CODE, self.external, begin=pc, end=pc)

    def external(self, cpu, pc, size, unused):
        args = [cpu.reg_read(reg.UC_ARM64_REG_X0 + n) for n in range(5)]
        result = 0
        if pc == 0xd7028:
            self.packing.append(tuple(args[1:3] + [args[4]]))
            cpu.reg_write(reg.UC_ARM64_REG_PC, 0x93f80)
            return
        if pc == 0xd7400:
            cpu.mem_write(args[0], bytes(cpu.mem_read(args[1], args[2])))
            result = args[0]
        elif pc == 0xd6ed8:
            self.sends.append((args[0], bytes(cpu.mem_read(args[1], args[2])), args[3]))
            result = self.sent
        elif pc == 0xd8450:
            self.waits.append(tuple(args[:3]))
            result = self.wait_result
        elif pc == 0xd7f88:
            # This extra branch depends on the original pairing-mode bits.
            # Its callee is intentionally substituted, with no hardware effects.
            self.mode_calls.append(tuple(args[1:5]))
        cpu.reg_write(reg.UC_ARM64_REG_X0, result & 0xffffffffffffffff)
        cpu.reg_write(reg.UC_ARM64_REG_PC, cpu.reg_read(reg.UC_ARM64_REG_LR))

    def call(self, method, first, second, *, present=True, sent=40, wait=0, reply=0):
        cpu = self.cpu
        address, opcode, response, offset = METHODS[method]
        cpu.mem_write(OWNER, bytes(0x4000))
        cpu.mem_write(OWNER + 48, struct.pack("<Q", MCU if present else 0))
        cpu.mem_write(OWNER + offset, struct.pack("<H", reply))
        cpu.mem_write(RESULT, b"\x55" * 4)
        for n in range(9):
            cpu.reg_write(reg.UC_ARM64_REG_X0 + n, 0)
        for n, value in ((0, OWNER), (1, first), (2, second), (3, RESULT), (8, STATUS)):
            cpu.reg_write(reg.UC_ARM64_REG_X0 + n, value & 0xffffffffffffffff)
        cpu.reg_write(reg.UC_ARM64_REG_SP, STACK)
        cpu.reg_write(reg.UC_ARM64_REG_LR, STOP)
        self.sent, self.wait_result = sent, wait
        self.packing, self.sends, self.waits, self.mode_calls = [], [], [], []
        cpu.emu_start(address, STOP, count=3000)
        assert cpu.reg_read(reg.UC_ARM64_REG_PC) == STOP
        result, = struct.unpack("<i", cpu.mem_read(RESULT, 4))
        if not present:
            assert result == -1 and not self.packing and not self.sends and not self.waits
            return
        assert self.packing == [(1, opcode, 2)]
        assert len(self.sends) == 1
        target, packet, mode = self.sends[0]
        assert target == MCU and mode == 1 and len(packet) == 40
        assert packet[:5] == bytes((0xaa, 1, opcode, first & 255, second & 255))
        assert packet[5:39] == bytes(34)
        # The real stock formatter also supplies byte 39, its host checksum.
        if sent != 40:
            assert result == -1 and not self.waits
        else:
            assert self.waits == [(OWNER, 1000, response)]
            assert result == (-1 if wait else reply)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("library", type=Path)
    args = parser.parse_args()
    host = StationHost(args.library)
    checksums = {}
    count = 0
    for method in METHODS:
        for first, second in ((0, 0), (1, 2), (1, 5), (2, 2), (0x1c, 5), (257, 258)):
            host.call(method, first, second, reply=0x1234)
            checksums[method, first, second] = host.sends[0][1][39]
            count += 1
        # First/second parameter truncation is original host behavior only. It
        # does not establish valid app-level pairing ranges or device capacity.
        assert checksums[method, 1, 2] == checksums[method, 257, 258]
        assert checksums[method, 1, 2] != checksums[method, 1, 5]
        for options in ({"present": False}, {"sent": -1}, {"sent": 39},
                        {"wait": -1}, {"wait": 1}, {"reply": 0xffff}):
            host.call(method, 1, 2, **options)
            count += 1
    print(f"PASS {count} stock V2 host discovery/pairing command and failure checks")
    print("Discovery opcode 0x2c / reply 0x4a, pairing opcode 2 / reply 8; role 1, 40-byte SPI, 1000ms wait")
    print("Synthetic MCU transport only. Compatible receive firmware and real pairing remain unavailable.")


if __name__ == "__main__":
    main()
