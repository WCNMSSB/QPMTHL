"""Replay the HM01 SW097 link callbacks with synthetic GAP events and timers.

Run alongside verify_dk_button.py. No radio, firmware update, or tracker IO.
"""
from pathlib import Path
import argparse
import struct

import unicorn as uc
from unicorn import arm_const as r

from verify_dk_button import Firmware, ROM, RAM, FLAGS, PAYLOAD, STOP, STACK

ROLE = RAM + 0x45e4
TIMER_SLEEP = ROLE - 0x14
TIMER_SCAN = ROLE - 0x78


class Recovery(Firmware):
    def __init__(self, image):
        super().__init__(image)
        self.delay = {}
        self.jobs = {}
        self.adv_types = []
        self.adv_starts = 0
        self.power = []
        m = self.m
        # Simulate GPIO, timers and BLE APIs. Enter power routines only to
        # record their invocation. No host Bluetooth or OS calls are issued.
        for addr in [0x5ca, 0x5d4, 0x624, 0x62e, 0x7914, 0x7928, 0x82e8, 0x861c, 0x8674, 0x8798,
                     0x87e0, 0x883a, 0x8938, 0x14ee0, 0x15160, 0x1529c, 0x15ed4, 0x1aab8, 0x1ad94]:
            m.hook_add(uc.UC_HOOK_CODE, self.external, begin=ROM+addr, end=ROM+addr)
        # Registration paths for the power timer and the scan timer.
        self.run(0x16a96, 0x16aa2)
        self.run(0x16af0, 0x16afc)
        assert self.jobs[TIMER_SLEEP] == 0x153dc
        assert self.jobs[TIMER_SCAN] == 0x14fd8

    def external(self, m, address, length, user):
        o = address - ROM
        a, b, c = (m.reg_read(reg) for reg in [r.UC_ARM_REG_R0, r.UC_ARM_REG_R1, r.UC_ARM_REG_R2])
        if o == 0x8614:
            m.mem_write(b, bytes(39) + b'\x01')  # bond flag, no real address
        elif o == 0x14ee0:
            self.jobs[a] = (b & ~1) - ROM
        elif o == 0x15160:
            self.delay[a] = b
        elif o == 0x1529c:
            self.delay.pop(a, None)
        elif o == 0x8798:
            self.adv_types.append(m.mem_read(a, 1)[0])
        elif o == 0x883a:
            self.adv_starts += 1
        elif o in (0x15ed4, 0x1ad94):
            self.power.append(o)
            m.emu_stop()
            return
        else:
            return super().external(m, address, length, user)
        m.reg_write(r.UC_ARM_REG_PC, m.reg_read(r.UC_ARM_REG_LR))

    def run(self, entry, end=STOP-ROM):
        m = self.m
        m.reg_write(r.UC_ARM_REG_R0, PAYLOAD)
        m.reg_write(r.UC_ARM_REG_SP, STACK)
        m.reg_write(r.UC_ARM_REG_LR, STOP | 1)
        m.emu_start(ROM + entry + 1, ROM + end, count=8192)
        assert m.reg_read(r.UC_ARM_REG_PC) == ROM + end or self.power

    def lost(self, reason, role):
        self.m.mem_write(ROLE, bytes([role]))
        self.m.mem_write(PAYLOAD, bytes([5, 0, 0, 0, 1, reason]))
        self.run(0x2474)

    def connect(self):
        self.m.mem_write(PAYLOAD, bytes([1, 0, 0, 0, 1]) + bytes(20))
        self.run(0x2474)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('firmware', type=Path)
    image = parser.parse_args().firmware.read_bytes()
    for role in (0, 1):
        for reason in (0x08, 0x13, 0x16):
            fw = Recovery(image)
            fw.arm()
            assert fw.key() == ['bb 12 01 5e']
            fw.lost(reason, role)
            if reason == 0x16:
                assert fw.power == [0x15ed4]
                continue
            assert not fw.power and fw.delay == {TIMER_SLEEP: 180000, TIMER_SCAN: 1000}
            fw.run(fw.jobs[TIMER_SCAN])
            assert fw.adv_types == [2] and fw.adv_starts == 1
            fw.connect()
            assert not fw.power and TIMER_SLEEP not in fw.delay
            fw.arm()
            assert fw.key() == ['bb 12 02 bc']
            bat, = fw.event(3, bytes.fromhex('aa 0a 00'))
            frame = bytes.fromhex(bat)
            assert len(frame) == 13 and frame[:2] == b'\xbb\x0a' and frame[5] == reason
            fw.lost(reason, role)
            fw.run(fw.jobs[TIMER_SLEEP])
            assert fw.power == [0x1ad94]
    print('PASS HM01 SW097 Thumb: master/slave, peer vs local loss, timers, directed adv, press count, BB 0A reason')


if __name__ == '__main__':
    main()
