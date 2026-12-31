"""Offline verification of HM01 b97 short-press notification with the user's firmware.

Runs the original Thumb request dispatcher, button dispatcher, reply formatter
and CRC routine in Unicorn. The connected BLE stack and physical key events
are simulated. This script never accesses a tracker or writes to firmware.
"""
import argparse
import hashlib
import struct
from pathlib import Path

import unicorn as uc
from unicorn import arm_const as r

DIGEST = '75e5df6d5f4dffd20f89678e2b65d8afd4bf705ea9d1254eee6dbc9d417b28e7'
ROM = 0x1000000
RAM = 0x20000000
FLAGS = RAM + 0x3D0C
EVENT = RAM + 0x8000
PAYLOAD = EVENT + 16
STOP = ROM + 0x24000
STACK = RAM + 0xBFF0


class Firmware:
    def __init__(self, image):
        if hashlib.sha256(image).hexdigest() != DIGEST:
            raise ValueError('Expected Neo3 5.13.7 b5902 Swift_hm01_20230707_b97.bin')
        self.m = m = uc.Uc(uc.UC_ARCH_ARM, uc.UC_MODE_THUMB | uc.UC_MODE_MCLASS)
        m.mem_map(ROM, 0x25000, uc.UC_PROT_READ | uc.UC_PROT_EXEC)
        m.mem_write(ROM, image)
        m.mem_map(RAM, 0xc000)
        # Copy the same initial flags as the startup code at 0x2c5c.
        m.mem_write(FLAGS, image[0x21ec0:0x2240c])
        m.mem_write(RAM + 0x3e72, bytes([1]))  # subscribed
        m.mem_write(RAM + 0x45e4 + 0xc, bytes([1]))  # connected link
        m.mem_write(RAM + 0x45e4 + 0x14, bytes([1]))  # local LED indication
        self.notifications = []
        self.keys = []
        self.led = 0
        self.writes = []
        m.hook_add(uc.UC_HOOK_MEM_WRITE, self.record_write, begin=FLAGS, end=FLAGS+0x2f)
        # Only stub logging, memory utilities, link checks, local LED and actual radio IO.
        for addr in [0x5ac, 0x8614, 0x5a2, 0x5c0, 0x7a0, 0x785c, 0x7874, 0xdbc0, 0xe2c8]:
            m.hook_add(uc.UC_HOOK_CODE, self.external, begin=ROM+addr, end=ROM+addr)

    def record_write(self, m, access, address, size, val, user):
        self.writes.append((address - FLAGS, size, val))

    def external(self, m, address, length, user):
        o = address - ROM
        a, b, c = (m.reg_read(reg) for reg in [r.UC_ARM_REG_R0, r.UC_ARM_REG_R1, r.UC_ARM_REG_R2])
        if o == 0x5ac and a == ROM + 0x1b4ec:
            self.keys.append(bytes(m.mem_read(c, 40)).split(b'\0')[0].decode())
        elif o == 0x5a2:
            m.mem_write(a, bytes(b))
        elif o in (0x5c0, 0x7a0):
            m.mem_write(a, bytes(m.mem_read(b, c)))
        elif o in (0x785c, 0x7874):
            self.led += 1
        elif o == 0xdbc0:
            m.reg_write(r.UC_ARM_REG_R0, 0)
        elif o == 0xe2c8:
            assert (a & 255) == 1 and (a >> 16 & 255) == 2
            self.notifications.append(bytes(m.mem_read(b, c & 65535)))
        m.reg_write(r.UC_ARM_REG_PC, m.reg_read(r.UC_ARM_REG_LR))

    def event(self, event, payload):
        self.writes.clear()
        self.notifications.clear()
        m = self.m
        m.mem_write(EVENT, struct.pack('<III', event, PAYLOAD, len(payload)))
        m.mem_write(PAYLOAD, payload)
        m.reg_write(r.UC_ARM_REG_R0, EVENT)
        m.reg_write(r.UC_ARM_REG_SP, STACK)
        m.reg_write(r.UC_ARM_REG_LR, STOP | 1)
        m.emu_start(ROM + 0x1b341, STOP, count=8192)
        assert m.reg_read(r.UC_ARM_REG_PC) == STOP
        return [p.hex(' ') for p in self.notifications]

    def key(self, kind=2):
        return self.event(1, struct.pack('<II', 0x8000, kind))

    def arm(self):
        assert self.event(3, bytes.fromhex('aa 12 00')) == ['bb 12 00 00']
        assert self.writes == [(3, 1, 1)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('firmware', type=Path)
    fw = Firmware(parser.parse_args().firmware.read_bytes())
    fw.m.mem_write(RAM + 0x4258, b'example_000000000')  # synthetic identity
    answer, = fw.event(3, bytes.fromhex('aa 01 00'))
    info = bytes.fromhex(answer)
    assert len(info) == 64 and info[:2] == b'\xbb\x01'
    assert info[21:26] == b'C2210' and info[43:48] == b'SW097'
    assert fw.key() == [] and fw.keys[-1] == 'BUTTON_SHORT_PRESSED'
    assert fw.led == 1
    fw.arm()
    for kind in (0, 1, 3, 4, 5, 6, 8):
        assert fw.key(kind) == [] and fw.writes == []
    assert fw.key() == ['bb 12 01 5e']
    assert fw.writes == [(5, 1, 1)]
    fw.arm()  # must not reset the existing counter
    assert fw.key() == ['bb 12 02 bc']
    assert fw.writes == [(5, 1, 2)]
    assert fw.key() == ['bb 12 03 e2']
    assert fw.writes == [(5, 1, 3), (3, 1, 0), (5, 1, 0)]
    assert fw.key() == []
    fw.arm()
    assert fw.key() == ['bb 12 01 5e']
    print('PASS HM01 C2210 SW097 Thumb: local LED, AA 12 00 ACK, three verified presses, mute and rearm')


if __name__ == '__main__':
    main()
