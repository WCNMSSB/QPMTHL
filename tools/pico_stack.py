"""Extract and audit the local PICO 5.15.4 tracking libraries and CPU models.

This offline tool accepts the sparrow full OTA. It never mounts partitions,
loads vendor binaries or starts services. Config files are opaque bytes.
"""
import argparse
import bz2
import ctypes
import hashlib
import json
import lzma
import re
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path, PurePosixPath
from zipfile import ZipFile, ZIP_STORED

if __package__:
    from .swift import fields, one, SWIFT_SHA
else:
    from swift import fields, one, SWIFT_SHA

META_SHA = '856e81e583585108add0164b96cab90d2c5062f4101531368c8bd455d065d819'

# Pinned separately from the build allowlist. The APK retains its own libc++.
STACK = {
    "/system_ext/lib64/libAlgSwiftBodyPose.so": "9ccb562cbdf3a64e86ad51a1cd0ccc7d025f0b692fd2eb7675a382f6b342fb8d",
    "/system_ext/lib64/libbytenn.so": "7110ffb610616d6fca8ae53c8329c4bf3d96b0b6e778c581b57407087e9aae8a",
    "/system_ext/lib64/libSNPE.so": "8f6622b217aa7166add13631225b0ea685a6a8edf00c0b43c9a3a8873b6a3fd8",
    "/system_ext/lib64/libc++_shared.so": "1e9f12fc55f998a7cb911c9dee5f1eb8822ef21174e869f4b02a628d5ae0c2b4",
    "/system_ext/lib64/libpico_controller_tracking.pxr.so": "f8ff808fc00dc5d8a9b360c47d0507f058ca3fd3ab2e8c637155a597f5a43023",
    "/system_ext/lib64/libtianti_shm_dynamic.so": "baa3d9a437bf269cb98a297a89737aeb947b345c0566a9d382d94cadb5a64580",
    "/system_ext/lib64/libQnnCpu.so": "779535f14ffc389f317f8090e07cba06af1f421a5265e515e642f4a5e4a45e06",
    "/system_ext/lib64/libQnnSystem.so": "d6122498d627c46e255ffd1af7d4189f74ef4479f6fc0150fbfc30c9ed91eb0e",
    "/system/etc/AlgSwift/s2/cpu/e2e_0_5/model/tracker2_p1_20250429.bytenn": "6220eda3a24eb8c4911e2191d87e31b4f08699ee3309ead65f1895dc9a6d22c2",
    "/system/etc/AlgSwift/s2/cpu/e2e_0_6/model/tracker3_p1_20250429.bytenn": "791a46b8c291ed63a30e2c24a45cbe8b7feb494419cfe0f5a152e512d43b812d",
    "/system/etc/AlgSwift/s2/cpu/e2e_0_8_0/model/tracker5_forearm_p1_20250429.bytenn": "64f94807288f3f82c099ea1887e62f40cf8438425972db16532d2fbbd1d8f472",
    "/system/etc/AlgSwift/s2/cpu/e2e_0_8_1/model/tracker5_knee_p1_20250506.bytenn": "0bf1312f73800c73ea13d2f6905aa3f18af1290d78f1249729c6c8df34d12a67",
    "/system/etc/AlgSwift/s2/cpu/e2e_1_5/model/tracker2_p0_20250429.bytenn": "ab358d069568e3da3a206ff20c0dede16cf93cb897bbf414b5fcc4cf8fc70c05",
    "/system/etc/AlgSwift/s2/cpu/e2e_1_6/model/tracker3_p0_20250429.bytenn": "3b0b72e4cbcc24e90670ba758c077b795f45c92614241277366dc86834f2e722",
    "/system/etc/AlgSwift/s2/cpu/e2e_1_8_0/model/tracker5_forearm_p0_20250429.bytenn": "677c2194d519a4d16bfe97f9b0f8877bae5c8cca4178f2b13ac17e6dc202fc3a",
    "/system/etc/AlgSwift/s2/cpu/e2e_1_8_1/model/tracker5_knee_p0_20250506.bytenn": "6dbbce07f2d9bf8f7a04b2493817b107cdcce682f27647a86667c27555502ce6",
    "/system/etc/AlgSwift/s2/cpu/foot/model/0822_Foot_LSTM_40hz_lightweight.bytenn": "6af19f050acf1bd46b5db1f11d490a85ec9513a97042cdd802226c6b43b2740f",
    "/system/etc/pxr/sensor/config/swift_body_online.json.cpt": "53a095155e7efc0f132e5bd5158857b3ff35549b94ac36d57eefbb67286b7ef8",
    "/system/etc/pxr/sensor/config/swift_body_online_b.json.cpt": "0e9a8b967a480581ce51a96efd541a51442958add6a2128074e36dff603a94ff",
    "/system/etc/pxr/sensor/config/swift_tracker_offline.json.cpt": "3656b54bd47e06a8a58f2cd5051aa730caf221d501d435fe668f5079ff4485ea",
    "/system/etc/pxr/sensor/config/swift_tracker_online.json.cpt": "b12f7bcd86cc679b282e14beec07665dc6cd27abc6fa84cec4c598022053d1b8",
    "/system/etc/pxr/sensor/config/swift_tracker_online_b.json.cpt": "a38b143e93c9db5950c0eacaa96e1df28c2e1fda6bea63611aef666b087129ec",
    "/system/etc/pxr/sensor/config/swift_tracker_online_sparrow.json.cpt": "b12f7bcd86cc679b282e14beec07665dc6cd27abc6fa84cec4c598022053d1b8",
    "/system/etc/pxr/sensor/p5p_idlist_swift/SwiftHashIDlist.csv": "3337e520f7087546afd344938096df30741501796032664616ad5be56f7379bb"
}
SERVICES = {
    "/system_ext/etc/init/stationservice.rc": "1fac583f323dcb8ffecb725e1cad2df097aee159fe594ab2b15c54a3e618ad15",
    "/system_ext/etc/init/pvrtrackingservice.rc": "61ac4b8797685fea7a4c768966fbd96b0e2cf9ec8675dba1e3c373eea921c821",
    "/system_ext/etc/init/sensorproviderservice.rc": "fcd252d4f909ec458e81ac00d82a993b3fa3f94adf0fa117526c63518e9cf9a4",
    "/system_ext/lib64/libtrackingclient.pxr.so": "ef512d999cf91df1d50c911e390940c49cd32bb65f6473a505b817d35cf78c1a",
    "/system_ext/lib64/libtrackerclient.pxr.so": "c989bdd2827cbfe549c3055c92e2bf5b9f164fc146370634005c4adaf0c63c26",
    "/system_ext/lib64/libpvrtrackingservice.so": "80ab86cabb5159d33b3c19c94ee7e4cb93d5c39e62dd99d94658fb91fee855c6",
    "/system_ext/lib64/libstationopticsservice.so": "44d135d0057e1e6ca1d8a304e757ecf7834be4a53a05d56b05424ab6a969d8df"
}


# Presence of a symbol or path is evidence of an interface, not a test of it.
MARKERS = {
    'libtrackingclient.pxr.so': ('startSwiftTrackerPairing', 'startTrackerPairing',
                                'GetBodyTrackingData', 'GetSwiftImuData', 'SetRawTrackerImuCallback'),
    'libtrackerclient.pxr.so': ('PicoStation-new', 'StartTrackerPairing', 'GetTrackerCalibration',
                               'GetTrackerInfoForAlg'),
    'libpvrtrackingservice.so': ('StationSwiftSDK', 'startSwiftCalibration', 'libSlam.so',
                                 'libpico_controller_tracking.pxr.so', 'alg_controller_init_aicontainer'),
    'libstationopticsservice.so': ('/dev/spidev0.0', 'PicoStation-new', 'StartTrackerPairing',
                                   '/mnt/vendor/factory/camera/6dof_camera_moduleId.json',
                                   '/mnt/vendor/pvr/tracker/tracker_info_data.json'),
    'libpico_controller_tracking.pxr.so': (
        '/system/etc/pxr/sensor/config/', 'swift_tracker_online_sparrow.json.cpt',
        'swift_body_online.json.cpt', 'p5p_idlist_swift/SwiftHashIDlist.csv',
        'alg_controller_init_tracker', 'alg_controller_init_aicontainer',
        'alg_controller_init_calibPara_tracker_with_sn', 'alg_controller_update_imu_tracker_with_head_length',
        'alg_controller_update_all_image_with_head_with_sn', 'alg_set_swift_mode', 'alg_set_human_height',
        'getAlgorithmTrackerResult', 'SwiftTrackerPosePredictor', 'SwiftBodyPosePredictor',
        'AddImageAndUpdatePose', 'PredictBodyPose', 'GetBonesResult'),
    'libAlgSwiftBodyPose.so': ('AIContainer', 'setLatestImuData', 'getLatestResultWithPred',
                               'resetModelState', 'libQnnCpu.so', 'libQnnSystem.so'),
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def payload(f):
    with ZipFile(f) as ota:
        info = ota.getinfo('payload.bin')
        if info.compress_type != ZIP_STORED:
            raise ValueError('expected stored OTA payload')
    f.seek(info.header_offset)
    name, extra = struct.unpack_from('<HH', f.read(30), 26)
    f.seek(name + extra, 1)
    magic, version, size, signature = struct.unpack('>4sQQI', f.read(24))
    if (magic, version, size, signature) != (b'CrAU', 2, 221209, 267):
        raise ValueError('unexpected payload header')
    meta = f.read(size)
    if sha(meta) != META_SHA:
        raise ValueError('expected sparrow 5.15.4 full OTA manifest')
    return f.tell() + signature, {one(p, 1).decode(): p for p in fields(meta, 13)}


class Partition:
    """Populate just the required EROFS blocks in a sparse temporary file."""

    def __init__(self, f, base, part, image):
        self.f, self.base, self.image = f, base, image
        self.loaded = set()
        self.dirs = {}
        self.ops = []
        self.lz4 = ctypes.CDLL('liblz4.so.1').LZ4_decompress_safe_partial
        self.lz4.argtypes = [ctypes.c_char_p, ctypes.c_void_p, ctypes.c_int,
                             ctypes.c_int, ctypes.c_int]
        with image.open('wb') as out:
            out.truncate(one(one(part, 7), 1))
        for op in fields(part, 8):
            kind = one(op, 1)
            if kind in (6, 7):  # ZERO and DISCARD already read as zeros
                continue
            extents = [(one(e, 1) * 4096, one(e, 2) * 4096) for e in fields(op, 6)]
            self.ops.append((kind, extents, one(op, 2, 0), one(op, 3), one(op, 8)))
        self.fill(0, 131072)

    def fill(self, lo, hi):
        with self.image.open('r+b') as out:
            for i, (kind, extents, offset, size, digest) in enumerate(self.ops):
                if i in self.loaded or not any(x < hi and x+n > lo for x, n in extents):
                    continue
                self.f.seek(self.base + offset)
                data = self.f.read(size)
                if hashlib.sha256(data).digest() != digest:
                    raise ValueError(f'OTA block hash mismatch in {self.image.name} op {i}')
                data = {0: lambda d: d, 1: bz2.decompress, 8: lzma.decompress}[kind](data)
                if len(data) != sum(n for _, n in extents):
                    raise ValueError('unexpected OTA operation length')
                for x, n in extents:
                    out.seek(x)
                    out.write(data[:n])
                    data = data[n:]
                self.loaded.add(i)

    def dump(self, path, flag):
        # dump.erofs may complain about unrelated inodes in the sparse image.
        return subprocess.check_output(['dump.erofs', '--path=' + str(path), flag, self.image],
                                       stderr=subprocess.PIPE, text=True)

    def extents(self, path):
        return [tuple(map(int, re.findall(r'\d+', line)))
                for line in self.dump(path, '-e').splitlines() if '..' in line]

    def read(self, path):
        parent = PurePosixPath('/')
        for name in PurePosixPath(path).parts[1:]:
            if parent not in self.dirs:
                for _, _, _, _, offset, end, _ in self.extents(parent):
                    self.fill(offset, end)
                listing = self.dump(parent, '--ls')
                self.dirs[parent] = {n: int(i) for i, n in re.findall(
                    r'^\s*(\d+)\s+\d+\s+(\S+)$', listing, re.M)}
            inode = self.dirs[parent][name] * 32
            self.fill(inode, inode + 65536)
            parent /= name
        extents = self.extents(path)
        self.fill(min(e[4] for e in extents), max(e[5] for e in extents))
        data = bytearray()
        with self.image.open('rb') as inp:
            for _, lo, _, length, offset, _, n in extents:
                if len(data) != lo or not 0 < length <= 1 << 26:
                    raise ValueError(f'unexpected EROFS extent in {path}')
                inp.seek(offset)
                block = inp.read(n)
                if n < length:
                    block = block.lstrip(b'\0')
                    buf = ctypes.create_string_buffer(length)
                    if self.lz4(block, buf, len(block), length, length) != length:
                        raise ValueError(f'bad LZ4 block in {path}')
                    block = buf.raw
                data.extend(block[:length])
        return data


def elf(data):
    """Inspect a pinned Android arm64 library without executing it."""
    if data[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', data, 18)[0] != 183:
        raise ValueError('expected an AArch64 ELF64 shared object')
    off = struct.unpack_from('<Q', data, 40)[0]
    size, count, names = struct.unpack_from('<3H', data, 58)
    headers = [struct.unpack_from('<IIQQQQIIQQ', data, off + i*size) for i in range(count)]

    def string(blob, start):
        return blob[start:blob.index(b'\0', start)].decode()

    sections = {string(data, headers[names][4] + h[0]): data[h[4]:h[4]+h[5]]
                for h in headers if h[1] != 8}  # Ignore SHT_NOBITS.
    table = sections['.dynstr']
    needed = [string(table, value) for tag, value in struct.iter_unpack('<qQ', sections['.dynamic'])
              if tag == 1]
    exports, required = set(), set()
    for pos, info, other, index, _, _ in struct.iter_unpack('<IBBHQQ', sections['.dynsym']):
        bind = info >> 4
        if index and bind in (1, 2) and other & 3 in (0, 3):
            exports.add(string(table, pos))
        elif not index and bind == 1:
            required.add(string(table, pos))
    hashes = {key: sha(sections[key]) for key in ('.text', '.dynsym', '.dynstr', '.rodata', '.data')
              if key in sections}
    return needed, exports, required, hashes


def compare_runtime(stage, swift):
    if not swift.is_file() or sha(swift.read_bytes()) != SWIFT_SHA:
        raise ValueError('expected original PvrSwift 2.0.5 APK')
    with ZipFile(swift) as apk:
        app = apk.read('lib/arm64-v8a/libc++_shared.so')
    system = (stage / 'libc++_shared.so').read_bytes()
    _, app_names, _, app_sections = elf(app)
    _, sys_names, _, sys_sections = elf(system)
    if app_names != sys_names or app_sections != sys_sections or len(sys_sections) != 5:
        raise ValueError('incompatible C++ runtime symbols or sections')
    shared = {}
    for lib in sorted(stage.glob('*.so')):
        needed, _, required, _ = elf(lib.read_bytes())
        if 'libc++_shared.so' in needed:
            shared[lib.name] = len(required & app_names)
    return {'swift_sha256': SWIFT_SHA, 'apk_runtime_sha256': sha(app),
            'ota_runtime_sha256': sha(system), 'matching_section_sha256': app_sections,
            'matching_exports': len(app_names), 'strong_imports_matching_runtime': shared}


def extract(ota, destination, swift=None):
    ota, destination = Path(ota), Path(destination)
    if not ota.is_file():
        raise ValueError('regular OTA ZIP required')
    report = {'payload_manifest_sha256': META_SHA, 'files': {}, 'audit_only': {}}
    with ota.open('rb') as f, tempfile.TemporaryDirectory() as work:
        base, parts = payload(f)
        stage = Path(work) / 'stage'
        stage.mkdir()
        images = {name: Partition(f, base, parts[name], Path(work) / (name + '.img'))
                  for name in ('system_ext', 'system')}
        for path, expected in {**STACK, **SERVICES}.items():
            name = path.split('/')[1]
            data = images[name].read(path.removeprefix('/system_ext'))
            if sha(data) != expected:
                raise ValueError(f'unexpected file hash for {path}')
            info = {'sha256': expected, 'size': len(data)}
            if path.endswith('.so'):
                info['needed'] = elf(data)[0]
                markers = MARKERS.get(PurePosixPath(path).name, ())
                if markers:
                    info['strings'] = [s for s in markers if s.encode() in data]
                    if len(info['strings']) != len(markers):
                        raise ValueError(f'missing interface evidence for {path}')
            if path in SERVICES:
                if path.endswith('.rc'):
                    info['init'] = data.decode().split('\n\n', 1)[0].splitlines()
                report['audit_only'][path] = info
                continue
            relative = path.removeprefix('/system_ext/lib64/').removeprefix('/system/etc/')
            target = stage / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
            info['relative'] = relative
            report['files'][path] = info
        if swift is not None:
            report['runtime'] = compare_runtime(stage, Path(swift))
        (stage / 'report.json').write_text(json.dumps(report, indent=2, sort_keys=True) + '\n')
        # Publish only after all OTA operations, files and optional ABI checks pass.
        shutil.copytree(stage, destination, dirs_exist_ok=True, copy_function=shutil.copyfile)
    return report


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('ota', type=Path)
    parser.add_argument('destination', type=Path)
    parser.add_argument('--swift', type=Path, help='verify the C++ runtime in the original PvrSwift APK')
    args = parser.parse_args()
    result = extract(args.ota, args.destination, args.swift)
    print(f"Verified {len(result['files'])} files and audited {len(result['audit_only'])} service files")
    print(args.destination / 'report.json')
