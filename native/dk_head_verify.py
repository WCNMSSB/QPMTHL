"""Offline check of Neo3 DK calibration head selection and argument layout.

Unicorn executes the pinned service's recordImuData method. Its pose lookup,
mutex, logging, string copy and algorithm call are isolated test substitutes.
Only synthetic data is used. No device, calibration or model is run.
"""
import argparse
from pathlib import Path
import random
import struct

import unicorn as uc
from unicorn import arm64_const as reg
if __package__:
    from .dk_input_verify import machine, SP
else:
    from dk_input_verify import machine, SP

STACK = SP+4096
OWNER = SP+8192
IMU = SP+10240
NAME = SP+11264
FLAGS = SP+12288
CALL = 0x17f000
RETURN = CALL+8


class Reference:
    def __init__(self, library):
        self.cpu = m = machine(library)
        code = library.read_bytes()
        for page in (0xf7000,0x15a000,0x15b000,0x15d000,0x168000,CALL):
            m.mem_map(page,4096)
            if page == 0xf7000:m.mem_write(page,code[page:page+4096])
        m.reg_write(reg.UC_ARM64_REG_TPIDR_EL0,SP)
        m.mem_write(0x168560,struct.pack('<Q',OWNER))
        m.mem_write(0x1683f0,struct.pack('<Q',FLAGS))
        self.inputs = bytes(96)
        self.heads = (bytes(64),bytes(64))
        self.matched = True
        self.result = 0
        self.calls = []
        self.lookups = 0
        self.locks = []

        def external(cpu, pc, size, user):
            def x(number):return cpu.reg_read(reg.UC_ARM64_REG_X0+number)
            if pc in (0x15b200,0x15b210):
                assert x(0)==OWNER+0x1c0
                self.locks.append(pc)
            elif pc == 0x15d6a0:
                assert x(0)==OWNER and x(1)==struct.unpack_from('<q',self.inputs)[0]
                cpu.mem_write(x(2),self.heads[0])
                cpu.mem_write(x(3),self.heads[1])
                cpu.reg_write(reg.UC_ARM64_REG_W0,int(self.matched))
                self.lookups += 1
            elif pc == 0x15ada0:
                assert x(1)==NAME
                cpu.mem_write(x(0),bytes(cpu.mem_read(NAME,24)))
            elif pc == CALL:
                assert x(0)==IMU
                self.calls.append((bytes(cpu.mem_read(x(0),96)),
                                   bytes(cpu.mem_read(x(1),24)),
                                   bytes(cpu.mem_read(x(2),64))))
                cpu.reg_write(reg.UC_ARM64_REG_W0,self.result & 0xffffffff)
            elif pc != 0x15aaf0:
                raise AssertionError('Unexpected external service operation')
            cpu.reg_write(reg.UC_ARM64_REG_PC,cpu.reg_read(reg.UC_ARM64_REG_LR))
        for pc in (0x15b200,0x15b210,0x15d6a0,0x15ada0,0x15aaf0,0x15aaa0,0x15aa90,CALL):
            m.hook_add(uc.UC_HOOK_CODE,external,begin=pc,end=pc)

    def record(self, stamp, first, second, *, enabled=True, algorithm=True, matched=True, result=0):
        m = self.cpu
        self.inputs = struct.pack('<qq10d',stamp,stamp-1000000000,*range(1,11))
        self.heads = (first,second)
        self.matched,self.result = matched,result
        self.calls,self.lookups,self.locks = [],0,[]
        m.mem_write(OWNER,bytes(512))
        m.mem_write(OWNER+72,struct.pack('<Q',CALL if algorithm else 0))
        m.mem_write(OWNER+488,struct.pack('<I',int(enabled)))
        m.mem_write(FLAGS,bytes(8))
        m.mem_write(IMU,self.inputs)
        name = b'\x06imu\0'+bytes(19)  # NDK short string, no allocation or identifier.
        m.mem_write(NAME,name)
        m.reg_write(reg.UC_ARM64_REG_SP,STACK)
        m.reg_write(reg.UC_ARM64_REG_X0,OWNER)
        m.reg_write(reg.UC_ARM64_REG_X1,IMU)
        m.reg_write(reg.UC_ARM64_REG_X2,NAME)
        m.reg_write(reg.UC_ARM64_REG_LR,RETURN)
        m.emu_start(0xf76b8,RETURN,count=300)
        assert m.reg_read(reg.UC_ARM64_REG_PC)==RETURN
        assert self.locks==[0x15b200,0x15b210]
        status = m.reg_read(reg.UC_ARM64_REG_W0)
        if status>=1<<31:status-=1<<32
        selected = first if abs(struct.unpack_from('<q',first)[0]-stamp)<abs(
            struct.unpack_from('<q',second)[0]-stamp) else second
        selected_time = struct.unpack_from('<q',selected)[0]
        if not enabled:
            assert status==0 and not self.calls and self.lookups==0
        elif not algorithm or not matched or not selected_time:
            assert status==-1 and not self.calls and self.lookups==int(algorithm)
        else:
            # Bytes 8..31 stay intact. The four orientation fields at
            # 32..63 change from [a,b,c,d] to [b,c,d,a]. Axis semantics
            # and the upstream pose provider are outside this test.
            expected=selected[:32]+selected[40:64]+selected[32:40]
            assert status==result and self.lookups==1
            assert self.calls==[(self.inputs,name,expected)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('library',type=Path)
    args = parser.parse_args()
    ref = Reference(args.library)
    rng = random.Random(513719)
    def head(stamp):return struct.pack('<q7d',stamp,*(rng.uniform(-3,3) for _ in range(7)))
    for i in range(512):
        t = rng.randrange(100000000000,200000000000)
        dt0,dt1 = rng.randrange(-10000000,10000001),rng.randrange(-10000000,10000001)
        if i%4==0:dt1=-dt0
        ref.record(t,head(t+dt0),head(t+dt1),result=(0,3,7,-1)[i%4])
    t = 150000000000
    first,second = head(t-100),head(t+100)
    ref.record(t,first,second,enabled=False)
    ref.record(t,first,second,algorithm=False)
    ref.record(t,first,second,matched=False)
    ref.record(t,head(0),head(0))
    ref.record(1,head(0),head(t))
    # The copy itself does not validate quaternion or floating-point values.
    # A future real producer still needs valid tracking flags and numbers.
    special=struct.pack('<q7d',t,-0.0,1.0,-2.0,float('inf'),float('nan'),0.25,-0.5)
    ref.record(t,special,second)
    print('PASS DK head record 512 selections including equal distances, byte-exact orientation field order, '
          'return propagation and 6 disabled/missing/invalid-data boundaries')
    print('No live head pose, coordinate-frame conversion, wear calibration or game pose tested.')


if __name__=='__main__':
    main()
