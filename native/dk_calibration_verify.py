"""Execute the hash-pinned stock setCalibState ARM64 method on synthetic nodes.

Algorithm calls, locks, logs, string copy and tree allocation are test substitutes.
This verifies dispatch/return rules only, never model, radio or wearer success.
"""
from pathlib import Path
import argparse, struct
if __package__:
 from .dk_input_verify import machine,SP
else:
 from dk_input_verify import machine,SP
from unicorn import arm64_const as r
import unicorn as u
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('library',type=Path)
lib=parser.parse_args().library
m=machine(lib)
b=lib.read_bytes()
for p in (0xf9000,0x15a000,0x15b000,0x15c000,0x15e000,0x17f000):
 m.mem_map(p,4096)
 if p==0xf9000:m.mem_write(p,b[p:p+4096])
m.mem_map(SP+0x4000,0xc000)
owner=SP+0x2000; nodes=[SP+0x4000,SP+0x4200];stub=0x17f000;done=stub+0xf00
calls=[];status=[0,0];roles=[7,8];heap=SP+0x6000;locks=[];events=[]
def p64(p,x):m.mem_write(p,struct.pack('<Q',x))
def p32(p,x):m.mem_write(p,struct.pack('<I',x))
def code(cpu,pc,size,_):
 global heap
 def x(n):return cpu.reg_read(r.UC_ARM64_REG_X0+n)
 ret=0
 if pc==0x15aaf0:pass
 elif pc in (0x15b200,0x15b210):locks.append(pc)
 elif pc==0x15ada0:cpu.mem_write(x(0),bytes(cpu.mem_read(x(1),24)))
 elif pc in (stub,stub+16,stub+32):
  raw=bytes(cpu.mem_read(x(0),24));idx=raw[1]-97
  assert idx in (0,1),raw
  calls.append((pc-stub,idx));ret=status[idx]
  if pc==stub+32:cpu.mem_write(x(1),struct.pack('<i',roles[idx]))
 elif pc==0x15aa40:
  assert x(0)==32
  ret=heap;heap+=64;cpu.mem_write(ret,bytes(64))
 elif pc in (0x15c440,0x15e9a0):pass
 elif pc==0x15b8d0:ret=owner
 elif pc==0x15e5b0:events.append((x(1),struct.unpack('<i',cpu.mem_read(x(2),4))[0]))
 else:raise AssertionError(hex(pc))
 cpu.reg_write(r.UC_ARM64_REG_X0,ret&0xffffffffffffffff)
 cpu.reg_write(r.UC_ARM64_REG_PC,cpu.reg_read(r.UC_ARM64_REG_LR))
for pc in (0x15aaf0,0x15b200,0x15b210,0x15ada0,0x15aa40,0x15c440,0x15e9a0,0x15b8d0,0x15e5b0,stub,stub+16,stub+32):m.hook_add(u.UC_HOOK_CODE,code,begin=pc,end=pc)
def run(old,new,codes=(0,0),role=(7,8),enabled=(True,True),count=2,calibrated=1):
 global calls,status,roles,heap,locks,events
 m.mem_write(owner,bytes(1024));m.mem_write(SP+0x4000,bytes(0x800));calls=[];status=codes;roles=role;heap=SP+0x6000;locks=[];events=[]
 end=owner+0x1b0
 p32(owner+488,old);p32(owner+640,calibrated);m.mem_write(owner+716,b'\1')
 p64(owner+80,stub);p64(owner+88,stub+16);p64(owner+96,stub+32)
 p64(owner+424,nodes[0] if count else end);p64(end,nodes[0] if count else 0)
 for i in range(count):
  ptr=nodes[i];p64(ptr+8,nodes[i+1] if i+1<count else 0);p64(ptr+16,nodes[i-1] if i else end)
  m.mem_write(ptr+32,bytes([2,97+i])+bytes(22));m.mem_write(ptr+216,bytes([int(enabled[i])]))
  p32(ptr+232,0xeeeeeeee)
 m.reg_write(r.UC_ARM64_REG_TPIDR_EL0,SP);m.reg_write(r.UC_ARM64_REG_SP,SP+0x1f00)
 m.reg_write(r.UC_ARM64_REG_X0,owner);m.reg_write(r.UC_ARM64_REG_X1,new);m.reg_write(r.UC_ARM64_REG_LR,done)
 m.emu_start(0xf8c5c,done,count=5000)
 assert m.reg_read(r.UC_ARM64_REG_PC)==done
 assert locks==[0x15b200,0x15b210]
 result=m.reg_read(r.UC_ARM64_REG_W0)
 return result,calls,struct.unpack('<I',m.mem_read(owner+488,4))[0],struct.unpack('<I',m.mem_read(owner+640,4))[0],events
for old in range(6):
 for new in range(6):
  result,calls,phase,calibrated,events=run(old,new)
  expected=[]
  if new not in (4,5) and old!=new:
   if old==1:expected=[(0,0),(0,1)]
   elif old==2:expected=[(16,0),(16,1)]
   elif old==3 and new==0:expected=[(32,0),(32,1)]
  assert calls==expected,(old,new,calls,expected)
  assert result==0,(old,new,result)
  if new in (4,5):
   assert phase==0 and not calibrated and events==[(110,0)]
  elif old==3 and new==0:
   assert phase==0 and calibrated==1 and events==[(111,1)]
  else:
   assert phase==new and calibrated==int(new==0) and not events
for codes,expected in [((7,0),128),((1,2),6),((0,4),16),((-1,0),0x80000000)]:
 for old in (1,2,3):
  result,calls,phase,calibrated,events=run(old,0,codes,calibrated=0)
  assert result==expected and phase==0 and not calibrated and not events
assert run(3,0,role=(7,7))[0]==16
for count in (0,1):
 result,calls,phase,calibrated,events=run(3,0,count=count)
 assert result==0 and calibrated==1 and events==[(111,1)]
 # This is deliberately evidence of stock false success with no pair.
 # The port's production controller must reject these conditions.
result,calls,phase,calibrated,events=run(1,0,enabled=(False,True))
assert result==0 and calls==[(0,1)]
print('PASS stock DK calibration 36 transitions, dispatch order, masks, cancellation, duplicate roles and empty/single-device false-success boundaries')
print('Synthetic service containers and algorithm substitutes only; no wearer or live data tested.')
