"""Check the Sparrow IMU argument packing and time arithmetic on an isolated ARM64 CPU.

This is an offline test of selected instructions, not an implementation of the radio
protocol or a tracking session. No application, service or vendor code runs on a device.
"""
from pathlib import Path
import math
import struct
import sys
import tempfile

import unicorn as uc
from unicorn import arm64_const as reg

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from tools.pico_stack import Partition, SERVICES, STACK, payload, sha

SERVICE = '/system_ext/lib64/libpvrtrackingservice.so'
CONTROLLER = '/system_ext/lib64/libpico_controller_tracking.pxr.so'
SP = 0x2000000
FP = SP + 0x1000
DATA = SP + 0x2000
HEAD0 = SP + 0x3000
HEAD1 = SP + 0x4000


def cpu(image, path, pages):
    if sha(image) != {**SERVICES, **STACK}[path]:
        raise ValueError('unexpected 5.15.4 library ' + path)
    m = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
    for page in pages:
        # These pages of both pinned builds have matching file offsets and virtual addresses.
        m.mem_map(page, 4096)
        m.mem_write(page, bytes(image[page:page+4096]))
    m.mem_map(SP, 0x6000)
    m.reg_write(reg.UC_ARM64_REG_SP, SP)
    m.reg_write(reg.UC_ARM64_REG_X29, FP)
    return m


def run(m, start, end):
    m.emu_start(start, end, count=500)
    if m.reg_read(reg.UC_ARM64_REG_PC) != end:
        raise AssertionError('unexpected branch in ' + hex(start))


def packing(service, flag):
    # processTrackerEvent() already has a Station event on its stack at this point.
    # Fill each internal float with its byte offset to expose reordering, not sensor values.
    m = cpu(service, SERVICE, (0x10a000, 0x10b000, 0x134000, 0x135000, 0x137000))
    for offset in range(24, 108, 4):
        m.mem_write(FP - 208 + offset, struct.pack('<f', float(offset)))
    m.mem_write(FP - 124, struct.pack('<f', flag))
    m.mem_write(FP - 200, struct.pack('<Q', 12345678901))

    def stub(cpu, pc, size, user):
        if pc == 0x1348f0:  # allocation for the initial 12 doubles
            assert cpu.reg_read(reg.UC_ARM64_REG_X0) == 96
            cpu.reg_write(reg.UC_ARM64_REG_X0, DATA)
        elif pc == 0x137aa0:  # vector expansion, storage is already reserved here
            vector = cpu.reg_read(reg.UC_ARM64_REG_X0)
            source = cpu.reg_read(reg.UC_ARM64_REG_X1)
            _, end, _ = struct.unpack('<QQQ', cpu.mem_read(vector, 24))
            assert end == DATA + 96
            cpu.mem_write(end, bytes(cpu.mem_read(source, 8)))
            cpu.mem_write(vector + 8, struct.pack('<QQ', end + 8, DATA + 192))
        else:  # service singleton, never dispatch a call on the object
            cpu.reg_write(reg.UC_ARM64_REG_X0, SP + 0x5000)
        cpu.reg_write(reg.UC_ARM64_REG_PC, cpu.reg_read(reg.UC_ARM64_REG_LR))

    for pc in (0x1348f0, 0x137aa0, 0x135268):
        m.hook_add(uc.UC_HOOK_CODE, stub, begin=pc, end=pc)
    run(m, 0x10a6a0, 0x10a6a4)  # constant used by the extended event comparison
    run(m, 0x10ae18, 0x10b5b4)  # stop before ControllerSlam::updateTrackerImu()
    count = m.reg_read(reg.UC_ARM64_REG_X3)
    assert m.reg_read(reg.UC_ARM64_REG_X2) == DATA
    assert m.reg_read(reg.UC_ARM64_REG_X4) == 12345678901
    expected = (60, 24, 28, 32, 36, 40, 44, 48, 52, 56, 76, 80)
    if flag == 1:
        expected += (88, 76, 92, 96, 100, 104)
    assert count == len(expected)
    assert struct.unpack('<%dd' % count, m.mem_read(DATA, count * 8)) == expected
    return count


def timing(controller, count, t0, imu, t1):
    # alg_controller_update_imu_tracker_with_head_length() compares the two head
    # timestamps before building the time fraction. Restrict execution to those blocks.
    m = cpu(controller, CONTROLLER, (0x2c0000, 0x2c1000, 0xc4b000, 0xc4c000))
    m.mem_write(SP + 356, struct.pack('<i', count))
    for ptr, stamp in ((HEAD0, t0), (HEAD1, t1)):
        m.mem_write(ptr, struct.pack('<q', stamp))
    m.reg_write(reg.UC_ARM64_REG_X22, HEAD0)
    m.reg_write(reg.UC_ARM64_REG_X21, HEAD1)
    m.reg_write(reg.UC_ARM64_REG_X20, imu)
    if count <= 8:
        run(m, 0x2c0a94, 0x2c0aa4)
        return
    if t0 == t1:
        run(m, 0x2c0a94, 0x2c0bb4)
        return
    run(m, 0x2c0a94, 0x2c0c40)
    # Skip vector construction, NaN filtering and head-pose validation. No inference.
    run(m, 0x2c0c84, 0x2c0e1c)
    run(m, 0x2c0f04, 0x2c0f50)

    def value(register):
        return struct.unpack('<d', struct.pack('<Q', m.reg_read(register)))[0]

    for r, ns in ((reg.UC_ARM64_REG_D9, t0), (reg.UC_ARM64_REG_D8, imu), (reg.UC_ARM64_REG_D10, t1)):
        assert math.isclose(value(r), ns * 1e-9, rel_tol=1e-12)
    assert math.isclose(value(reg.UC_ARM64_REG_D1), (imu - t0) / (t1 - t0), abs_tol=1e-9)


def main():
    if not __debug__:
        raise RuntimeError('run with Python assertions enabled')
    ota, = ROOT.glob('5.15.4-*.zip')
    with tempfile.TemporaryDirectory() as tmp, ota.open('rb') as f:
        base, parts = payload(f)
        image = Partition(f, base, parts['system_ext'], Path(tmp) / 'system_ext.img')
        service, controller = (image.read('/lib64/' + Path(n).name) for n in (SERVICE, CONTROLLER))
    assert [packing(service, flag) for flag in (0, 1, 2)] == [12, 18, 12]
    print('PASS Sparrow Station event to 12/18 double arguments and separate 64-bit timestamp')
    for count in (8, 12, 18):
        for offset in (0, 2500000, 7500000, 10000000):
            timing(controller, count, 10000000000, 10000000000 + offset, 10010000000)
    timing(controller, 12, 10000000000, 10000000000, 10000000000)
    print('PASS head/IMU timestamps scaled by 1e-9, interpolation fraction, short input and equal-time branches')


if __name__ == '__main__':
    main()
