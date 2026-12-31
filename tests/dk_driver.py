"""Isolated win64 Connect 10.6.7 body receiver for the synthetic DK test.

Only three local, pinned images are mapped into Unicorn. No DLL entry points,
OS services, network or external SteamVR instance. The input is the original
10.6.6 session queue message, not the expected joint array. All RVA values
below apply only to the three images in openvr_driver/bin/win64.
"""
from hashlib import sha256
from pathlib import Path
import struct

import pefile
from google.protobuf import descriptor_pool, message_factory
import unicorn as uc
from unicorn.x86_const import (
    UC_X86_REG_RAX as AX, UC_X86_REG_RCX as CX, UC_X86_REG_RDX as DX,
    UC_X86_REG_R8 as R8, UC_X86_REG_R9 as R9, UC_X86_REG_RSP as SP, UC_X86_REG_RIP as IP,
)

HASHES = {
    'driver_pico': '2be82060a898b0f0f123178bff5914cf6f8fe89c4d1c4c1c4e90206dd26b3132',
    'ps_common': '22dabadd722f1131ffa8a7af932defef31b706432205b6d3b958cf4a18f902d5',
    'ps_steamvr_driver_sdk': '00b2c7349b3377e21fb4699b2dfa3e3cf284184e4d113a8e43b2b4177fc6480c',
}
ROLES = ('Waist', 'LeftHip', 'RightHip', 'LeftKnee', 'RightKnee', 'Chest', 'LeftFoot',
         'RightFoot', 'LeftShoulder', 'RightShoulder', 'LeftElbow', 'RightElbow',
         'LeftWrist', 'RightWrist')
# BodyJointTypeToTrackerRole and the driver's per-role selection need
# independent expectations. E.g. the two feet do not use ankle positions.
POSITION = (0, 1, 2, 4, 5, 9, 10, 11, 16, 17, 18, 19, 20, 21)
ROTATION = (0, 1, 2, 1, 2, 9, 7, 8, 13, 17, 16, 17, 20, 21)
DR, SDK, CM = 0x180000000, 0x182000000, 0x184000000
API, SERVER, HOST, CONFIG, END = 0x100000, 0x101000, 0x102000, 0x103000, 0x104000
DEVICES, STRING, BRIDGE = 0x105000, 0x108000, 0x10c100
QUEUE, LOG, DELAY = 0x10f000, 0x110000, 0x111000
STACK, HEAP, TASK_HEAP = 0x11f008, 0x120000, 0x180000


class Driver:
    def __init__(self, directory):
        if not __debug__:
            raise RuntimeError('DK driver tests require Python assertions')
        self.directory = Path(directory)
        self.vm = u = uc.Uc(uc.UC_ARCH_X86, uc.UC_MODE_64)
        u.mem_map(API, 0x100000)
        self.crt = {}
        self.load('ps_common', CM)
        self.load('driver_pico', DR)
        image = self.load('ps_steamvr_driver_sdk', SDK)
        # Read the PC definitions from the pinned SDK for a second decoder.
        pool = descriptor_pool.DescriptorPool()
        for off in (0x214a00, 0x215ac0, 0x2185b0, 0x21b7a0):
            pool.AddSerializedFile(image[off:image.index(b'\x62\x06proto3', off)+8])

        def message(name):
            return message_factory.GetMessageClass(pool.FindMessageTypeByName('ps_rpc.'+name))

        self.joints = message('BodyJointLocationsEvent')
        self.state = message('UpdateBodyTrackerStateEvent')
        self.config = message('pico_connect.ChangeBodyTrackerConfigEvent')
        # Original SteamVRDriverCallback -> StreamingServiceStub -> server
        # virtual tables. Their queue and IVRServerDriverHost are test doubles.
        self.q(API+0x10, BRIDGE)
        self.q(BRIDGE, DR+0x84520)
        self.q(BRIDGE+0x18, SERVER)
        self.q(BRIDGE+0x1fd0, QUEUE)
        self.q(SERVER, DR+0x7bda8)
        self.q(SERVER+0x40, DEVICES)
        self.q(SERVER+0x48, CONFIG)
        self.q(DR+0x98ac0, HOST)
        for i in range(len(ROLES)):
            self.put(DEVICES+i*0x148+12, 'IQ', i, CONFIG)
        self.q(HOST, HOST+0x100)
        self.put(HOST+0x100, 'QQ', HOST+0x200, HOST+0x208)
        self.q(QUEUE, QUEUE+0x100)
        self.q(QUEUE+0x108, QUEUE+0x200)
        self.q(QUEUE+0x120, QUEUE+0x210)
        self.q(LOG, LOG+0x100)
        self.q(LOG+0x100, QUEUE+0x220)
        for base, size, callback in ((HOST, 9, self.host), (QUEUE, 33, self.enqueue)):
            u.mem_write(base+0x200, b'\xc3'*size)
            u.hook_add(uc.UC_HOOK_CODE, callback, begin=base+0x200, end=base+0x200+size-1)
        # The driver and SDK log through ps_base and MSVC streams. Only
        # formatting, clock and heap operations are substituted, never the
        # body parser, SDK conversion, role lookup or pose construction.
        for off in (0x9e428, 0x9e438, 0x9e3d8, 0x9e410):
            self.q(DR+off, QUEUE+0x220)
        for pc in (DR+0x672e0, DR+0x6c410, DR+0x6c416, DR+0x6c428, DR+0x11ae, DR+0x1d93,
                   SDK+0x1d4529, SDK+0x1d452f, SDK+0x1d4535, SDK+0x1f4b, SDK+0x935e,
                   SDK+0x851c, DR+0x6c596, DR+0x6c59c):
            u.hook_add(uc.UC_HOOK_CODE, self.runtime, begin=pc, end=pc)
        u.hook_add(uc.UC_HOOK_CODE, self.on_state, begin=DR+0x61060, end=DR+0x61060)
        u.hook_add(uc.UC_HOOK_CODE, self.on_body, begin=DR+0x60720, end=DR+0x60720)
        self.registered = {}
        self.poses = {}
        self.pending = []
        self.timer = None
        self.updates = []
        self.clock = 0

    def put(self, ptr, layout, *values):
        self.vm.mem_write(ptr, struct.pack('<'+layout, *values))

    def q(self, ptr, value):
        self.put(ptr, 'Q', value)

    def get(self, ptr, layout):
        fmt = struct.Struct('<'+layout)
        return fmt.unpack(self.vm.mem_read(ptr, fmt.size))

    def load(self, name, base):
        raw = (self.directory/(name+'.dll')).read_bytes()
        if sha256(raw).hexdigest() != HASHES[name]:
            raise ValueError('Expected the pinned win64 driver build of '+name+'.dll')
        pe = pefile.PE(data=raw)
        original = pe.OPTIONAL_HEADER.ImageBase
        imports = [(base+item.address-original, lib.dll, item.name)
                   for lib in pe.DIRECTORY_ENTRY_IMPORT for item in lib.imports]
        u = self.vm
        u.mem_map(base, pe.OPTIONAL_HEADER.SizeOfImage)
        image = pe.get_memory_mapped_image(ImageBase=base)
        u.mem_write(base, image)
        if name == 'ps_common':
            self.common = {s.name: base+s.address for s in pe.DIRECTORY_ENTRY_EXPORT.symbols}
        for address, lib, symbol in imports:
            if lib == b'ps_common.dll':
                self.q(address, self.common[symbol])
            elif symbol in (b'memcpy', b'memmove', b'memset', b'malloc', b'free'):
                pc = END+8+len(self.crt)*8
                self.crt[pc] = symbol
                self.q(address, pc)
                u.mem_write(pc, b'\xc3')
                u.hook_add(uc.UC_HOOK_CODE, self.memory, begin=pc, end=pc)
            else:
                self.q(address, 0)  # an unexpected dependency must stop the test
        return image

    def memory(self, u, pc, size, _):
        name, ptr = self.crt[pc], u.reg_read(CX)
        if name == b'malloc':
            assert 0 < ptr < 65536
            u.reg_write(AX, self.cursor)
            self.cursor += (ptr+15) & ~15
            assert self.cursor < self.limit
        elif name != b'free':
            src, n = u.reg_read(DX), u.reg_read(R8)
            assert 0 <= n < 65536
            if n:
                data = bytes([src & 255])*n if name == b'memset' else bytes(u.mem_read(src, n))
                u.mem_write(ptr, data)
            u.reg_write(AX, ptr)

    def runtime(self, u, pc, size, _):
        result = u.reg_read(CX)
        if pc in (DR+0x6c410, SDK+0x1d4529):
            self.put(result, 'QQ', LOG, 0)
        elif pc in (DR+0x6c416, SDK+0x1d452f, SDK+0x851c):
            if pc == SDK+0x851c:
                result = u.reg_read(DX)
            self.put(result, 'QQQQ', 0, 0, 0, 15)
        elif pc == DR+0x6c596:
            result = self.clock//100
        elif pc == DR+0x6c59c:
            result = 10_000_000
        u.reg_write(AX, result)
        sp = u.reg_read(SP)
        u.reg_write(IP, self.get(sp, 'Q')[0])
        u.reg_write(SP, sp+8)

    def host(self, u, pc, size, _):
        assert u.reg_read(CX) == HOST
        arg = u.reg_read(DX)
        if pc == HOST+0x200:  # TrackedDeviceAdded
            device = u.reg_read(R9)
            index, remainder = divmod(device-DEVICES, 0x148)
            name = bytes(u.mem_read(arg, 16)).split(b'\0')[0].decode()
            assert 0 <= index < len(ROLES) and not remainder and index not in self.registered
            assert u.reg_read(R8) == 3 and name == ROLES[index], (index, name)
            self.registered[index] = name
            # Stand in for SteamVR assigning an object index and activating
            # the device. Remember it across deactivation and re-enablement.
            self.put(device+8, 'I', index+20)
            self.put(device+0x140, 'B', 1)
            u.reg_write(AX, 1)
        else:  # TrackedDevicePoseUpdated
            index = arg-20
            assert pc == HOST+0x208 and index in self.registered and index not in self.poses
            assert u.reg_read(R9) == 280
            self.poses[index] = bytes(u.mem_read(u.reg_read(R8), 280))

    def on_body(self, u, pc, size, _):
        assert u.reg_read(CX) == BRIDGE and self.native is None
        self.native = bytes(u.mem_read(u.reg_read(DX), 0xce8))

    def on_state(self, u, pc, size, _):
        count, = self.get(u.reg_read(SP)+40, 'I')
        assert u.reg_read(CX) == BRIDGE and count <= 12
        ids = self.get(u.reg_read(R9), 'I'*count) if count else ()
        self.updates.append((bool(u.reg_read(DX) & 1), u.reg_read(R8) & 0xffffffff, ids))

    def enqueue(self, u, pc, size, _):
        if pc == QUEUE+0x220:
            u.reg_write(AX, u.reg_read(CX))  # stream formatting
            return
        assert u.reg_read(CX) == QUEUE
        ticket = u.reg_read(DX)
        job, = self.get(ticket, 'Q')
        vt, owner = self.get(job, 'QQ')
        assert owner == BRIDGE
        delay = u.reg_read(R8) & 0xffffffff
        if pc == QUEUE+0x210:
            assert delay == 2000 and vt == DR+0x85880 and self.timer is None
            u.mem_write(DELAY, bytes(u.mem_read(job, 16)))
            self.timer = self.clock+delay*1_000_000
        else:
            assert pc == QUEUE+0x200 and vt in (DR+0x85840, DR+0x857e0) and not delay
            self.pending.append(job)
        self.q(ticket, 0)
        u.reg_write(AX, 1)

    def call(self, fn, this, arg, task=False):
        u = self.vm
        # The event and its task use separate scratch arenas. No pointers
        # survive a poll except the delayed timer explicitly copied above.
        self.cursor, self.limit = (TASK_HEAP, API+0x100000) if task else (HEAP, TASK_HEAP)
        u.reg_write(SP, STACK)
        self.q(STACK, END)
        u.reg_write(CX, this)
        u.reg_write(DX, arg)
        u.emu_start(fn, END, count=1_000_000)
        assert u.reg_read(IP) == END and u.reg_read(SP) == STACK+8

    def task(self, job):
        vt, = self.get(job, 'Q')
        fn, = self.get(vt+8, 'Q')
        self.call(fn, job, 0, task=True)

    def process(self, code, data):
        assert len(data) < 16384 and not self.pending
        self.poses = {}
        self.native = None
        # Windows std::string. Include the empty update at disconnect.
        if len(data) <= 15:
            self.put(STRING, '16sQQ', data, len(data), 15)
        else:
            self.put(STRING, 'QQQQ', STRING+32, 0, len(data), 16383)
            self.vm.mem_write(STRING+32, data+b'\0')
        self.call(SDK+dict(J=0x21070, S=0x2a4a0, C=0x215d0)[code], API, STRING)
        assert len(self.pending) == int(code != 'S')
        while self.pending:
            self.task(self.pending.pop(0))
        assert (self.native is not None) == (code == 'J')
        return self.poses

    def select(self, roles):
        settings = self.config()
        for idx, joint in enumerate(POSITION):
            settings.config.add(joint_type=joint, enable_flag=idx in roles)
        assert not self.process('C', settings.SerializeToString())
        selected = {i for i in range(14) if self.get(CONFIG+8+i*0x120, 'B')[0]}
        assert selected == set(roles)

    def advance(self, now):
        assert now >= self.clock
        events = []
        while self.timer is not None and self.timer <= now:
            self.poses = {}
            self.clock, self.timer = self.timer, None
            self.task(DELAY)
            events.append((self.clock, self.poses))
        self.clock = now
        return events
