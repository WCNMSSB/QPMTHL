"""Offline Connect 10.6.6 tracker-state and calibration routing checks.

Executes pinned ARM64 methods with synthetic state. OpenXR calls, listeners
and Android launch are test substitutes. No service, device or pose is used.
"""
import argparse
import hashlib
from pathlib import Path
import random
import struct
import sys
from zipfile import ZipFile

import unicorn as uc
from unicorn import arm64_const as reg

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT))
from tools.connect_font import SERVER, SERVER_SHA, PATCHED_SHA
from tools.connect_inputs import resources

DATA = 0x1000000
STACK = DATA+0x7000
OWNER = DATA+0x1000
VTABLE = DATA+0x2000
LISTENER = DATA+0x3000
OUTPUT = DATA+0x4000
STUB = 0x2000000
DONE = STUB+0xf00


class Reference:
    def __init__(self, image):
        if hashlib.sha256(image).hexdigest() not in (SERVER_SHA,PATCHED_SHA):
            raise ValueError('Expected stock or font-adapted Connect 10.6.6')
        m = self.cpu = uc.Uc(uc.UC_ARCH_ARM64,uc.UC_MODE_ARM)
        for page in (0x4bb000,0x592000,0x593000,0x5a8000,0x5a9000,0x644000):
            m.mem_map(page,4096)
            # This pinned ELF's executable PT_LOAD has VA = file offset + 0x1000.
            m.mem_write(page,image[page-0x1000:page])
        m.mem_map(0x7af000,4096)
        m.mem_map(0x7d4000,4096)
        m.mem_map(0x253000,4096)
        m.mem_map(STUB,4096)
        m.mem_map(DATA,0x10000)
        m.reg_write(reg.UC_ARM64_REG_TPIDR_EL0,DATA)
        self.ids = b''
        self.mode,self.mode_result,self.running = 0,0,True
        self.calls = []
        self.create_result,self.config_result=0,0

        def code(cpu, pc, size, user):
            def x(n):return cpu.reg_read(reg.UC_ARM64_REG_X0+n)
            if pc == STUB:
                cpu.mem_write(x(1),bytes([len(self.ids)])+self.ids+bytes(12-len(self.ids)))
                self.calls.append(('connected',))
            elif pc == STUB+16:
                cpu.mem_write(x(1),bytes(4))
                self.calls.append(('calibrated',))
            elif pc == STUB+32:
                self.calls.append(('notify',x(1),bytes(cpu.mem_read(x(2),13))))
            elif pc == STUB+48:
                raise AssertionError('Uncalibrated trackers must not query or publish body pose')
            elif pc == STUB+64:
                cpu.reg_write(reg.UC_ARM64_REG_W0,int(self.running))
                cpu.reg_write(reg.UC_ARM64_REG_PC,cpu.reg_read(reg.UC_ARM64_REG_LR))
                return
            elif pc == STUB+80:
                cpu.mem_write(x(1),struct.pack('<i',self.mode))
                cpu.reg_write(reg.UC_ARM64_REG_W0,self.mode_result & 0xffffffff)
                cpu.reg_write(reg.UC_ARM64_REG_PC,cpu.reg_read(reg.UC_ARM64_REG_LR))
                return
            elif pc == STUB+96:
                self.calls.append(('launch',*struct.unpack('<ii',cpu.mem_read(x(1),8))))
            elif pc == 0x7af710:
                self.calls.append(('set_mode',x(1)))
                cpu.reg_write(reg.UC_ARM64_REG_W0,self.create_result & 0xffffffff)
                cpu.reg_write(reg.UC_ARM64_REG_PC,cpu.reg_read(reg.UC_ARM64_REG_LR))
                return
            elif pc == STUB+112:
                self.calls.append(('set_parameters',x(1),bytes(cpu.mem_read(x(2),48))))
                cpu.reg_write(reg.UC_ARM64_REG_W0,self.config_result & 0xffffffff)
                cpu.reg_write(reg.UC_ARM64_REG_PC,cpu.reg_read(reg.UC_ARM64_REG_LR))
                return
            elif pc == 0x7af0a0:
                cpu.reg_write(reg.UC_ARM64_REG_PC,0x592378)
                return # Execute the original result-to-Result conversion.
            else:
                # Bypass only logging blocks. The original session,
                # mode and event branches and SwiftConfig stores still run.
                target = {0x5923cc:0x5923a0,0x4bb110:0x4bb264,0x4bb270:0x4bb798,0x4bb3e0:0x4bb798,
                          0x4bb534:0x4bb688,0x4bb6b4:0x4bb798}[pc]
                cpu.reg_write(reg.UC_ARM64_REG_PC,target)
                return
            cpu.reg_write(reg.UC_ARM64_REG_W0,0)
            cpu.reg_write(reg.UC_ARM64_REG_PC,cpu.reg_read(reg.UC_ARM64_REG_LR))
        for pc in (STUB,STUB+16,STUB+32,STUB+48,STUB+64,STUB+80,STUB+96,STUB+112,
                   0x7af0a0,0x7af710,0x5923cc,
                   0x4bb110,0x4bb270,0x4bb3e0,0x4bb534,0x4bb6b4):
            m.hook_add(uc.UC_HOOK_CODE,code,begin=pc,end=pc)

    def pointer(self, location, value):
        self.cpu.mem_write(location,struct.pack('<Q',value))

    def execute(self, start):
        m = self.cpu
        self.calls=[]
        m.reg_write(reg.UC_ARM64_REG_SP,STACK)
        m.reg_write(reg.UC_ARM64_REG_LR,DONE)
        m.emu_start(start,DONE,count=400)
        assert m.reg_read(reg.UC_ARM64_REG_PC)==DONE
        return struct.unpack('<i',struct.pack('<I',m.reg_read(reg.UC_ARM64_REG_W0)))[0]

    def defaults(self):
        m=self.cpu
        m.mem_write(OWNER,bytes(2048))
        m.mem_write(OUTPUT,bytes(256))
        m.reg_write(reg.UC_ARM64_REG_SP,STACK)
        for register,value in ((0,OWNER),(1,OUTPUT),(2,OUTPUT+128),(3,OUTPUT+160)):
            m.reg_write(reg.UC_ARM64_REG_X0+register,value)
        # Stop before TaskQueue construction; only the original field defaults run.
        m.emu_start(0x592f20,0x593090,count=200)
        assert m.reg_read(reg.UC_ARM64_REG_PC)==0x593090
        assert bytes(m.mem_read(OWNER+546,1))==b'\x01'
        assert bytes(m.mem_read(OWNER+0x443,1))==b'\0'

    def create(self, payload, enabled=True, mode_result=0, config_result=0):
        m=self.cpu
        self.create_result,self.config_result=mode_result,config_result
        m.mem_write(OWNER,bytes(2048))
        m.mem_write(OWNER+546,bytes([int(enabled)]))
        self.pointer(OWNER+104,123)
        self.pointer(OWNER+1056,STUB+112)
        m.mem_write(OUTPUT,payload)
        m.reg_write(reg.UC_ARM64_REG_X0,OWNER)
        m.reg_write(reg.UC_ARM64_REG_X1,OUTPUT)
        result=self.execute(0x5a83f0)
        expected=[]
        if enabled:
            expected=[('set_mode',1)]
            if mode_result==0:
                expected.append(('set_parameters',struct.unpack('<I',payload[:4])[0],payload[4:52]))
        assert self.calls==expected
        assert result==(2 if not enabled else mode_result or (-1 if config_result else 0))
        assert bytes(m.mem_read(OWNER+0x443,1))==bytes([int(enabled and not mode_result and not config_result)])

    def metadata(self, ids, enabled=True, active=True):
        m = self.cpu
        self.ids=ids
        m.mem_write(OWNER,bytes(2048))
        self.pointer(OWNER,VTABLE)
        self.pointer(OWNER+104,123)
        self.pointer(OWNER+832,LISTENER)
        self.pointer(LISTENER,VTABLE+0x200)
        self.pointer(VTABLE+232,0x5a9468)
        self.pointer(VTABLE+224,0x5a9374)
        self.pointer(VTABLE+200,STUB+48)
        self.pointer(VTABLE+0x200+80,STUB+32)
        self.pointer(OWNER+1024,STUB)
        self.pointer(OWNER+1040,STUB+16)
        m.mem_write(OWNER+546,bytes([int(enabled)]))
        m.mem_write(OWNER+0x443,bytes([int(active)]))
        m.reg_write(reg.UC_ARM64_REG_X0,OWNER)
        m.reg_write(reg.UC_ARM64_REG_X1,100000000000)
        m.reg_write(reg.UC_ARM64_REG_X2,OUTPUT)
        result=self.execute(0x5a8dc0)
        if enabled and active:
            expected=bytes([len(ids)])+ids+bytes(12-len(ids))
            assert result==-1 and self.calls==[('connected',),('calibrated',),('notify',0,expected)]
        else:
            assert result==2 and not self.calls

    def event_ids(self, ids):
        m = self.cpu
        source,target,array=OUTPUT,OUTPUT+256,OUTPUT+512
        m.mem_write(source,bytes([len(ids)])+ids+bytes(12-len(ids)))
        m.mem_write(target,bytes(48))
        m.mem_write(target+16,struct.pack('<iiQ',0,16,array))
        m.mem_write(array,b'\xa5'*64)
        m.reg_write(reg.UC_ARM64_REG_X0,source)
        m.reg_write(reg.UC_ARM64_REG_X1,target)
        self.execute(0x644450)
        count=struct.unpack('<i',m.mem_read(target+16,4))[0]
        assert count==len(ids)
        assert struct.unpack('<'+str(count)+'I',m.mem_read(array,4*count))==tuple(ids)

    def calibration(self, running, bridge, mode_result, mode, prompt):
        m = self.cpu
        self.running,self.mode_result,self.mode=running,mode_result,mode
        module,event=OWNER+4096,OUTPUT+1024
        m.mem_write(OWNER,bytes(512))
        self.pointer(OWNER+208,module)
        self.pointer(module,VTABLE)
        self.pointer(OWNER+88,LISTENER if bridge else 0)
        self.pointer(LISTENER,VTABLE+0x200)
        self.pointer(VTABLE+248,STUB+64)
        self.pointer(VTABLE+240,STUB+80)
        self.pointer(VTABLE+0x200+104,STUB+96)
        m.mem_write(event,bytes(40))
        m.mem_write(event+28,bytes([prompt]))
        m.reg_write(reg.UC_ARM64_REG_X0,OWNER)
        m.reg_write(reg.UC_ARM64_REG_X1,event)
        self.execute(0x4bb07c)
        if running and bridge:
            object_mode=int(mode_result==0 and mode!=0)
            assert self.calls==[('launch',object_mode,0 if object_mode else prompt)]
        else:
            assert not self.calls


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk',type=Path)
    args=parser.parse_args()
    with ZipFile(args.apk or resources()) as apk:ref=Reference(apk.read(SERVER))
    rng=random.Random(1066)
    ref.defaults()
    for i in range(256):
        ref.create(bytes(rng.randrange(256) for _ in range(52)))
        ids=bytes(rng.sample(range(1,256),i%13))
        ref.metadata(ids)
        ref.event_ids(ids)
    ref.metadata(bytes([3,17]),enabled=False)
    ref.metadata(bytes([3,17]),active=False)
    for enabled,mode_result,config_result in ((False,0,0),(True,-1,0),(True,0,-7),(True,0,2)):
        ref.create(bytes(52),enabled,mode_result,config_result)
    cases=0
    for running in (False,True):
        for bridge in (False,True):
            for result in (0,2,-7):
                for mode in (0,1,2):
                    for prompt in (0,1):
                        ref.calibration(running,bridge,result,mode,prompt)
                        cases+=1
    print('PASS Connect ARM64: constructor defaults, 256 tracker creations with exact 48-byte settings, '
          'creation failure guards, 256 connected-but-uncalibrated notifications, '
          '256 byte-ID event conversions, disabled/inactive guards and '+str(cases)+' calibration routes')
    print('Synthetic state only. No PC menu, live tracker, calibration or body pose is reported as verified.')


if __name__=='__main__':
    main()
