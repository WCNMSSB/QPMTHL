"""Differential test of the Neo3 b5902 forward clock fit on synthetic streams.

Uses the digest-checked service for code and settings, never loads it into an
Android application. Unicorn substitutes only allocator/deque storage, TLS,
and PLT routing. No Bluetooth, head poses or captured timestamps.
"""
import argparse
from pathlib import Path
import random
import struct
import subprocess
import tempfile

import unicorn as uc
from unicorn import arm64_const as reg
if __package__:
    from .dk_input_verify import machine, ROOT, SP
else:
    from dk_input_verify import machine, ROOT, SP

STATE = SP + 8192
STACK = SP + 4096
TRACKER = SP + 5120
OUTPUT = SP + 6144
PAGES = SP + 65536


def route(m, address, dest):
    # PLT destination points at the unmodified method in the same image.
    m.mem_write(address, struct.pack('<I', 0x14000000 | (((dest-address)//4) & 0x3ffffff)))


def reference(path):
    m = machine(path)
    code = path.read_bytes()
    m.mem_map(0xfc000, 4096)
    m.mem_write(0xfc000, code[0xfc000:0xfd000])
    m.mem_map(0x15a000, 4096)
    m.mem_map(0x15e000, 4096)
    m.mem_map(PAGES, 4096 * 10)
    m.reg_write(reg.UC_ARM64_REG_TPIDR_EL0, SP)
    route(m, 0x15eb40, 0xfc5d8)  # sensorToSystemTime
    route(m, 0x15eb60, 0xfc880)  # processWindowFull
    for pc in (0x15ead0, 0x15eb70, 0x15aaa0):
        m.mem_write(pc, struct.pack('<I', 0xd65f03c0))

    def storage(emulator, address, size, data):
        # The test arena holds at most eight consecutive deque pages. A reset
        # discards its pages. No data survives the next sequence.
        assert emulator.reg_read(reg.UC_ARM64_REG_X0) == STATE+8
        assert emulator.mem_read(STATE+48, 8) == bytes(8)
        start = PAGES
        emulator.mem_write(start, struct.pack('<8Q', *(start+4096*i for i in range(1,9))))
        emulator.mem_write(STATE+8, struct.pack('<5Q', start, start, start+64, start+64, 0))
    m.hook_add(uc.UC_HOOK_CODE, storage, begin=0x15eb70, end=0x15eb70)
    return m


def initialize(m):
    m.mem_write(STATE, bytes(232))
    m.reg_write(reg.UC_ARM64_REG_SP, STACK)
    m.reg_write(reg.UC_ARM64_REG_X0, STATE)
    # Construct Settings from the DK initializer. Stop before Android logging.
    m.emu_start(0xf8918, 0xf8950, count=30)
    assert m.reg_read(reg.UC_ARM64_REG_PC) == 0xf8950
    m.emu_start(0xfc3fc, 0xfc4a4, count=64)
    assert m.reg_read(reg.UC_ARM64_REG_PC) == 0xfc4a4
    m.mem_write(TRACKER + 440, struct.pack('<Q', STATE))
    m.reg_write(reg.UC_ARM64_REG_SP, STACK)
    m.reg_write(reg.UC_ARM64_REG_X19, OUTPUT)
    m.reg_write(reg.UC_ARM64_REG_X23, TRACKER)


def evaluate(m, sensor, reference_ns):
    # parseImuData converts unwrapped ticks and the supplied system reference
    # to seconds, runs the actual fit, then truncates its result to nanoseconds.
    ticks = struct.pack('<Q', sensor // 10000)
    m.mem_write(STACK + 56, ticks)
    m.mem_write(OUTPUT + 8, ticks)
    m.reg_write(reg.UC_ARM64_REG_X22, reference_ns)
    m.reg_write(reg.UC_ARM64_REG_X20, reference_ns)
    m.emu_start(0xfa858, 0xfa8c0, count=1024)
    assert m.reg_read(reg.UC_ARM64_REG_PC) == 0xfa8c0
    return struct.unpack('<q', m.mem_read(OUTPUT, 8))[0]


def streams():
    rng = random.Random(5137)
    for step, count, ppm in [(10000, 1400, 0), (1250, 3200, 450), (500, 2800, -350),
                             (100, 2600, 2200), (1200, 2900, -3500), (250, 78000, 20)]:
        sensor = (0xffffff - 10 * step) * 10000
        system = 430000000000
        batch = []
        for i in range(count):
            dt = step * 10000
            # Long gaps test restart, short bursts test the lead bound.
            if count < 70000 and i in (531, 620, 2100):
                dt = {531: 1000000000, 620: 1700000000, 2100: 2300000000}[i]
            sensor += dt
            system += dt + dt * ppm // 1000000
            jitter = rng.randrange(1000000)
            if count < 70000:
                if i % 341 in (11, 12, 13):
                    jitter += 53000000
                if 830 < i < 1080:
                    jitter += 17000000
            arrival = system + jitter
            batch.append((sensor, max(arrival, batch[-1][1]) if batch else arrival))
        yield batch


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('library', type=Path)
    args = p.parse_args()
    m = reference(args.library)
    cases = list(streams())
    data = bytearray(struct.pack('>I', len(cases)))
    for case in cases:
        data.extend(struct.pack('>I', len(case)))
        for pair in case:
            data.extend(struct.pack('>qq', *pair))
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(['javac', '--release', '8', '-d', tmp, 'swift/src/dev/qph/swift/DkClock.java',
                        'tests/DkClockVectors.java'], cwd=ROOT, check=True)
        result = subprocess.run(['java', '-cp', tmp, 'dev.qph.swift.DkClockVectors'], cwd=ROOT,
                                input=data, capture_output=True, check=True)
    offset = 0
    for j, case in enumerate(cases):
        initialize(m)
        previous = 0
        for i, (sensor, local) in enumerate(case):
            expected = evaluate(m, sensor, local)
            actual, = struct.unpack_from('>q', result.stdout, offset)
            if actual != expected:
                raise ValueError(f'Clock mismatch, case {j} index {i} error {actual-expected} ns')
            assert previous <= actual <= local + 100001
            previous = actual
            offset += 8
    assert offset == len(result.stdout)
    print('PASS DK clock fit,', offset//8, 'synthetic timestamp pairs match ARM64 to the nanosecond')


if __name__ == '__main__':
    main()
