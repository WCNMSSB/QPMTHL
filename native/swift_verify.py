"""Offline regression for PvrSwift 2.0.5. Never loads a client library or accesses a device."""

import argparse
import hashlib
import io
import struct
import zipfile
from swift_xr import IL2CPP, plugin_module
from pathlib import Path

import unicorn as uc
from elftools.elf.elffile import ELFFile
from unicorn.arm64_const import (
    UC_ARM64_REG_D0, UC_ARM64_REG_LR, UC_ARM64_REG_PC, UC_ARM64_REG_S0,
    UC_ARM64_REG_SP, UC_ARM64_REG_TPIDR_EL0, UC_ARM64_REG_W0, UC_ARM64_REG_X0,
)

SWIFT_SHA = "948181c9aff45b1c11cd23e39229588c6f48118c5acce279f6d3440d32dc78fa"
BASE, EXTERNAL, STOP = 0x100000, 0x3000000, 0x4000000
VM, ENV, VM_TABLE, ENV_TABLE, JAVA_REF = 0x312000, 0x313000, 0x314000, 0x315000, 0x316000
JNI_SLOTS = {6: "FindClass", 21: "NewGlobalRef", 31: "GetObjectClass",
             33: "GetMethodID", 35: "CallObjectMethodV", 94: "GetFieldID",
             113: "GetStaticMethodID"}
TRACKING = "libtrackingclient.pxr.so"
CLIENTS = {"swift": [TRACKING], "tracking": [TRACKING, "libstationclient.pxr.so"],
           "controller_service": ["libpxrcontrollerclient.pxr.so"]}


def require(condition, message):
    if not condition:
        raise ValueError(message)


class MissingClients:
    """A single-threaded AArch64 test fixture for the three pinned JNI binaries."""

    def __init__(self, data):
        self.cpu = m = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
        self.imports = {}
        self.attempts = []
        m.mem_map(BASE, 0x80000)
        m.mem_map(0x200000, 0x100000)  # stack
        m.mem_map(0x310000, 0x10000)   # TLS and Java interface tables
        m.reg_write(UC_ARM64_REG_TPIDR_EL0, 0x311000)
        m.mem_map(EXTERNAL, 0x10000)
        m.mem_write(EXTERNAL, bytes.fromhex("c0035fd6") * (0x10000 // 4))  # ret
        m.hook_add(uc.UC_HOOK_CODE, self.external, begin=EXTERNAL, end=EXTERNAL + 0xffff)
        self.ptr(VM, VM_TABLE)
        self.ptr(ENV, ENV_TABLE)
        self.ptr(VM_TABLE + 6 * 8, self.stub("GetEnv"))
        for slot, name in JNI_SLOTS.items():
            self.ptr(ENV_TABLE + slot * 8, self.stub(name))

        elf = ELFFile(io.BytesIO(data))
        for seg in elf.iter_segments():
            if seg["p_type"] == "PT_LOAD":
                m.mem_write(BASE + seg["p_vaddr"], seg.data())
        symbols = elf.get_section_by_name(".dynsym")
        self.exports = {s.name: BASE + s["st_value"] for s in symbols.iter_symbols()
                        if s["st_shndx"] != "SHN_UNDEF"}
        for section in (".rela.dyn", ".rela.plt"):
            for r in elf.get_section_by_name(section).iter_relocations():
                kind = r["r_info_type"]
                if kind == 1027:  # R_AARCH64_RELATIVE
                    target = BASE
                elif kind in (257, 1025, 1026):  # ABS64, GLOB_DAT, JUMP_SLOT
                    symbol = symbols.get_symbol(r["r_info_sym"])
                    target = (self.stub(symbol.name) if symbol["st_shndx"] == "SHN_UNDEF"
                              else BASE + symbol["st_value"])
                else:
                    raise ValueError(f"unsupported relocation {kind}")
                self.ptr(BASE + r["r_offset"], target + r["r_addend"])
        init = elf.get_section_by_name(".init_array")
        if init:
            raw = m.mem_read(BASE + init["sh_addr"], init["sh_size"])
            for (address,) in struct.iter_unpack("<Q", raw):
                self.call(address)

    def ptr(self, address, value):
        self.cpu.mem_write(address, struct.pack("<Q", value))

    def stub(self, name):
        address = EXTERNAL + 4 * len(self.imports)
        self.imports[address] = name
        return address

    def external(self, m, addr, size, userdata):
        name = self.imports[addr]
        a, b, c = (m.reg_read(UC_ARM64_REG_X0 + i) for i in range(3))
        result = 0
        if name == "dlopen":
            self.attempts.append(m.mem_read(a, 100).split(b"\0", 1)[0].decode())
        elif name == "GetEnv":
            self.ptr(b, ENV)
        elif name in JNI_SLOTS.values():
            result = JAVA_REF  # This test assumes the declared Java classes and fields exist.
        elif name == "memcpy":
            m.mem_write(a, bytes(m.mem_read(b, c)))
            result = a
        elif name == "syscall" and a == 178:  # gettid for C++ static initialization
            result = 1
        elif name not in ("dlsym", "dlerror", "__android_log_print", "printf", "__cxa_atexit",
                          "pthread_mutex_lock", "pthread_mutex_unlock", "pthread_cond_broadcast"):
            raise ValueError(f"unexpected external call {name}")
        m.reg_write(UC_ARM64_REG_X0, result)

    def call(self, name, receiver=ENV, kind="int"):
        m = self.cpu
        for i in range(8):
            m.reg_write(UC_ARM64_REG_X0 + i, 0)
        m.reg_write(UC_ARM64_REG_X0, receiver)
        m.reg_write(UC_ARM64_REG_X0 + 1, JAVA_REF if receiver == ENV else 0)
        m.reg_write(UC_ARM64_REG_D0, 0)
        m.reg_write(UC_ARM64_REG_SP, 0x2fff00)
        m.reg_write(UC_ARM64_REG_LR, STOP)
        m.emu_start(self.exports.get(name, name), STOP, count=50000)
        require(m.reg_read(UC_ARM64_REG_PC) == STOP, f"{name} did not return")
        if kind == "object":
            return m.reg_read(UC_ARM64_REG_X0)
        register, src, dst = {"int": (UC_ARM64_REG_W0, "<I", "<i"),
                              "float": (UC_ARM64_REG_S0, "<I", "<f"),
                              "double": (UC_ARM64_REG_D0, "<Q", "<d")}[kind]
        return struct.unpack(dst, struct.pack(src, m.reg_read(register)))[0]


def exercise(lib, data):
    test = MissingClients(data)
    require(test.call("JNI_OnLoad", VM) == 0x10006, f"{lib}: JNI_OnLoad failed")
    if lib == "controller_service":
        prefix = "Java_com_bytedance_pico_hwapi_controller_ControllerServiceInterface_"
        test.call(prefix + "nativeForceInit")
        require(test.call(prefix + "nativeCheckInit") == 0, "expected uninitialized controller")
        print(f"{lib}: JNI 1.6, nativeCheckInit=false")
    else:
        checks = [s for s in test.exports if s.startswith("Java_com_pvr_swift_")]
        if lib == "tracking":
            checks += ["PT_Get" + s for s in ("HeadTrackingData", "BodyTrackingData", "ControllerData",
                                             "SupportedTrackingMode", "ConnectTrackerCount",
                                             "HandStateWithMask", "HandStateWithParam")]
        require(len(checks) == (33 if lib == "swift" else 10), f"{lib}: unexpected method count")
        special = {"getDevices": ("object", 0), "getTrackerDevices": ("object", 0),
                   "getHeadTrackingData": ("object", 0), "getGuessHeight": ("float", -1.0),
                   "getFootPositionY": ("float", -10.0), "GetGuessHeight": ("double", -1.0),
                   "GetControllerProtocolType": ("int", -2)}
        for method in sorted(checks):
            kind, expected = special.get(method.rsplit("_", 1)[-1], ("int", -1))
            value = test.call(method, kind=kind)
            require(value == expected, f"{method} returned {value}, expected {expected}")
        print(f"{lib}: JNI 1.6, {len(checks)} expected error returns")
    require(test.attempts == CLIENTS[lib], f"{lib}: unexpected dlopen list {test.attempts}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("official", type=Path)
    parser.add_argument("--repacked", type=Path, help="also compare Unity assets and original ARM64 libraries")
    args = parser.parse_args()
    raw = args.official.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == SWIFT_SHA, "expected sparrow 5.15.4 PvrSwift.apk")
    with zipfile.ZipFile(io.BytesIO(raw)) as original:
        for lib in CLIENTS:
            exercise(lib, original.read(f"lib/arm64-v8a/lib{lib}.so"))
        if args.repacked:
            with zipfile.ZipFile(args.repacked) as repacked:
                names = repacked.namelist()
                require(len(set(names)) == len(names), "duplicate APK entries")
                selected = [i.filename for i in original.infolist() if not i.is_dir() and
                            i.filename.startswith(("lib/arm64-v8a/", "assets/bin/Data/"))]
                for name in selected:
                    raw = original.read(name)
                    expected = plugin_module(raw) if name == IL2CPP and 'lib/arm64-v8a/libqphposes.so' in names else raw
                    require(expected == repacked.read(name), f"{name} differs")
                print(f"{len(selected)} ARM64 and Unity files checked including the P/Invoke module name")


if __name__ == "__main__":
    main()
