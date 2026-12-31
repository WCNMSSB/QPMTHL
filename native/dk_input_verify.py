"""Check synthetic DK notifications against Neo3 5.13.7 ARM64 and the production Java decoder.

Requires the original libpvrtrackingservice.so as a local input. No original
library or radio traffic is included in the source archive or derived vectors.
"""
import argparse
import hashlib
from pathlib import Path
import random
import struct
import subprocess
import tempfile

import unicorn as uc
from unicorn import arm64_const as reg

ROOT = Path(__file__).resolve().parents[1]
DIGEST = '9e7be0b8f0ff3c2118850bac4c73ad421e36f40a212116a06abce87f439addfd'
SP = 0x1000000
DATA = SP + 672
OUT = SP + 4096


def machine(path):
    image = path.read_bytes()
    if hashlib.sha256(image).hexdigest() != DIGEST:
        raise ValueError('Expected the Neo3 5.13.7 b5902 tracking service')
    m = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
    for page in (0x75000, 0xf6000, 0xf8000, 0xfa000):
        m.mem_map(page, 4096)
        m.mem_write(page, image[page:page+4096])
    m.mem_map(SP, 16384)
    m.reg_write(reg.UC_ARM64_REG_SP, SP)
    return m


def run(m, begin, end):
    m.emu_start(begin, end, count=256)
    assert m.reg_read(reg.UC_ARM64_REG_PC) == end


def sample(m, payload):
    # The GATT stack has already required 0xcc and length 27. readImuLoop
    # checks all 26 bytes and takes the high 5 bits of byte 25 as the id.
    m.mem_write(DATA, payload + bytes(14))
    m.reg_write(reg.UC_ARM64_REG_X19, 0x753d8)
    run(m, 0xf62bc, 0xf645c)
    checksum = m.reg_read(reg.UC_ARM64_REG_W9)
    m.mem_write(DATA+26, bytes([checksum]))
    # W10 was loaded before the stop. Continue through the comparison and
    # ID extraction with that same byte without moving a cached block's end.
    m.reg_write(reg.UC_ARM64_REG_W10, checksum)
    run(m, 0xf645c, 0xf6468)
    ident = m.reg_read(reg.UC_ARM64_REG_W23)
    # Run the first timestamp read and the complete ten scalar conversions
    # of parseImuData. No factory calibration or system-time fit is assumed.
    m.reg_write(reg.UC_ARM64_REG_X25, DATA)
    m.reg_write(reg.UC_ARM64_REG_X23, SP+8192)
    m.reg_write(reg.UC_ARM64_REG_X19, OUT)
    run(m, 0xfa1fc, 0xfa214)
    m.reg_write(reg.UC_ARM64_REG_X8, m.reg_read(reg.UC_ARM64_REG_X24))
    run(m, 0xfa360, 0xfa460)
    run(m, 0xfa890, 0xfa8b4)
    sensor, *values = struct.unpack('<Q10d', m.mem_read(OUT+8, 88))
    seq, = struct.unpack('<I', m.mem_read(SP+68, 4))
    return bytes([ident])+bytes(m.mem_read(DATA, 27)), struct.pack('>?QB10d', True, sensor, seq, *values)


def factory(m, raw):
    # Execute the service's actual float load, promotion and double store.
    # Skip Android logging entirely. Each entry is from a synthetic block.
    m.mem_write(DATA, raw)
    m.mem_write(SP+112, struct.pack('<QQQ', OUT, OUT, OUT+288))
    m.reg_write(reg.UC_ARM64_REG_X27, DATA)
    m.reg_write(reg.UC_ARM64_REG_X0, OUT)
    m.reg_write(reg.UC_ARM64_REG_X8, OUT+288)
    for i in range(36):
        m.reg_write(reg.UC_ARM64_REG_X22, i)
        run(m, 0xf8478 if i else 0xf847c, 0xf84b0)
    assert struct.unpack('<Q', m.mem_read(SP+120, 8))[0] == OUT+288
    return b'\x01'+struct.pack('>36d', *struct.unpack('<36d', m.mem_read(OUT, 288)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('library', type=Path)
    args = parser.parse_args()
    m = machine(args.library)
    rng = random.Random(5154)
    vectors = []
    for i in range(256):
        # Use synthetic data only. Include both signed extremes and every bit
        # pattern of the last status byte except unassigned device zero.
        data = bytearray(b'\xcc'+rng.randbytes(25))
        data[25] = ((i % 31 + 1) << 3) | (i % 8)
        if i < 4:
            data[4:24] = struct.pack('<10H', *([([0, 32767, 32768, 65535][i])]*10))
        frame, answer = sample(m, bytes(data))
        vectors.append((frame, answer))
        bad = bytearray(frame)
        bad[1 + (i % 27)] ^= 1 << (i % 8)
        vectors.append((bad, b'\0'))
        vectors.append((bytes([(frame[0] % 31) + 1])+frame[1:], b'\0'))
    blocks = []
    for i in range(64):
        raw = struct.pack('<36f', *(rng.uniform(-1e5, 1e5) for _ in range(36)))
        blocks.append((raw, factory(m, raw)))
    blocks += [(bytes(144), b'\0'), (b'\xff'*144, b'\0')]
    for i in range(36):
        raw = bytearray(blocks[0][0])
        struct.pack_into('<f', raw, 4*i, float('inf') if i % 2 else float('nan'))
        blocks.append((raw, b'\0'))
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(['javac', '--release', '8', '-d', tmp, 'swift/src/dev/qph/swift/DkImu.java',
                        'swift/src/dev/qph/swift/DkFactory.java', 'tests/DkImuVectors.java'], cwd=ROOT, check=True)
        raw = struct.pack('>I', len(vectors))+b''.join(row[0] for row in vectors)
        raw += struct.pack('>I', len(blocks))+b''.join(row[0] for row in blocks)
        result = subprocess.run(['java', '-cp', tmp, 'dev.qph.swift.DkImuVectors'], cwd=ROOT,
                                input=raw, capture_output=True, check=True)
        assert result.stdout == b''.join(row[1] for row in vectors+blocks)
    print('PASS 64 synthetic factory blocks against ARM64 float widening and 38 empty/non-finite rejections')
    print('PASS DK 256 ARM64 scalar/CRC/time/id comparisons, 256 corrupt and 256 other-device frames')


if __name__ == '__main__':
    main()
