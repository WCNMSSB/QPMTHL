"""Offline only. Verify Neo3 DK assets and run a single-use Android arm64 CPU worker.

Inputs are extracted read-only from a local ext4 system image. No adb, network,
Bluetooth, account or headset is used. No model or raw vendor log is exported.
"""
import argparse
import hashlib
import os
from pathlib import Path, PurePosixPath
import re
import shlex
import struct
import subprocess
import sys
import tempfile
import zipfile

if __package__:
    from .swift_probe import CPP, CPP_SHA, test_environment
else:
    from swift_probe import CPP, CPP_SHA, test_environment

HERE = Path(__file__).resolve().parent
NEO = HERE / 'dk_neo.sha256'
SERVICE = 'libpvrtrackingservice.so'
SWIFT = '948181c9aff45b1c11cd23e39229588c6f48118c5acce279f6d3440d32dc78fa'


def verify(path, expected):
    digest = hashlib.sha256()
    if path.is_symlink() or not path.is_file():
        raise ValueError('Missing regular file ' + path.name)
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            digest.update(chunk)
    if digest.hexdigest() != expected:
        raise ValueError('Unexpected input ' + path.name)


def manifest(text):
    results = {}
    for line in text.splitlines():
        digest, name = line.split()
        if (not re.fullmatch('[0-9a-f]{64}', digest) or name in results or
                not re.fullmatch(r'/system/(lib64/lib[\w.]+\.so|etc/AlgSwift/s1/(s|w|w_p|f)/model/'
                                 r'[a-zA-Z0-9_.]+\.cpt)', name)):
            raise ValueError('Invalid DK input manifest')
        results[name] = digest
    libs = {PurePosixPath(path).name for path in results if path.endswith('.so')}
    if libs != {SERVICE, 'libgflags.so', 'libAlgSwiftTracking.so', 'libAlgSwiftBodyPose1.0.so', 'libSNPE.so'}:
        raise ValueError('Expected five Neo3 libraries')
    for mode in ('s', 'w', 'w_p', 'f'):
        pair = [p for p in results if '/s1/' + mode + '/' in p]
        if (len(pair) != 2 or not any(p.endswith('.dlc.cpt') for p in pair)
                or not any(p.endswith('/snpe_inferencer.json.cpt') for p in pair)):
            raise ValueError('Expected one config and one model per DK mode')
    return results


def extract(image, apk, work):
    verify(apk, SWIFT)
    if not image.is_file():
        raise ValueError('A local Neo3 5.13.7 ext4 system image is required')
    paths = {}
    for remote, expected in manifest(NEO.read_text()).items():
        if remote.startswith('/system/lib64/'):
            name = PurePosixPath(remote).name
            target = work / ('reference' if name == SERVICE else 'libs') / name
        else:
            target = work / 'models' / remote.removeprefix('/system/etc/AlgSwift/')
        target.parent.mkdir(parents=True, exist_ok=True)
        # Both debugfs paths come from the validated manifest, never from a user argument.
        relative = target.relative_to(work)
        subprocess.run(['debugfs', '-R', f'dump {remote} {relative}', image.resolve()],
                       cwd=work, check=True, timeout=30, capture_output=True)
        verify(target, expected)
        paths[target] = expected
    with zipfile.ZipFile(apk) as source:
        runtime = work / 'libs' / CPP
        runtime.write_bytes(source.read('lib/arm64-v8a/' + CPP))
    verify(runtime, CPP_SHA)
    paths[runtime] = CPP_SHA
    return paths


KIT = 'dk-test/'
WORKER = 'dk-engine-test'
INPUT = 'qph-dk-input'
RUNTIME = 'system/app/QPHTracker/dk/'


def assets():
    result = {'libs/'+CPP: CPP_SHA}
    for remote, digest in manifest(NEO.read_text()).items():
        if remote.endswith('/'+SERVICE):
            continue  # The reference Android system service is never distributed.
        key = ('libs/'+PurePosixPath(remote).name if remote.endswith('.so')
               else 'models/'+remote.removeprefix('/system/etc/AlgSwift/'))
        result[key] = digest
    return result


def unpack_assets(module, work):
    """Re-use only hash-pinned data. Never run a prebuilt worker from an input ZIP."""
    paths = {}
    with zipfile.ZipFile(module) as archive:
        # 0.2.17 and 0.2.18 kept the data beside the offline probe. Select
        # one complete, unambiguous tree, never a mix of old and new files.
        roots = [root for root in (KIT, RUNTIME) if any(root+k in archive.namelist() for k in assets())]
        if len(roots) != 1:
            raise ValueError('Expected a single DK data tree')
        for name, digest in assets().items():
            key = roots[0]+name
            if archive.namelist().count(key) != 1 or archive.getinfo(key).file_size > 32 << 20:
                raise ValueError('Missing, oversized or duplicate DK file '+name)
            path = work / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(archive.read(key))
            verify(path, digest)
            paths[path] = digest
    return paths


def collect(image, module, apk, work, compiler, headers):
    if image:
        extract(image, apk, work)
    elif module:
        unpack_assets(module, work)
    else:
        raise ValueError('Supply --neo-system or a verified --neo-kit module')
    exe = build(work, compiler, headers)
    process = build(work, compiler, headers, stream=True)
    data = {RUNTIME+key: (work/key).read_bytes() for key in [*assets(), process.name]}
    data[KIT+exe.name] = exe.read_bytes()
    return data


def runtime_manifest(kit):
    """Pin the worker and its matching data inside the signed tracker APK."""
    expected = assets()
    names = sorted(expected.keys() | {INPUT})
    if {k[len(RUNTIME):] for k in kit if k.startswith(RUNTIME)} != set(names):
        raise ValueError('Unexpected DK runtime content')
    rows = []
    for name in names:
        digest = hashlib.sha256(kit[RUNTIME+name]).hexdigest()
        if name != INPUT and digest != expected[name]:
            raise ValueError('Unexpected DK data hash')
        rows.append(digest+'  '+name+'\n')
    return ''.join(rows).encode('ascii')


def build(work, compiler, headers, *, stream=False):
    cc = shlex.split(compiler)
    strict = ['-O2', '-Wall', '-Wextra', '-Werror', '-Wformat=2', '-fPIE', '-fstack-protector-strong']
    include = [] if not headers else ['-isystem', headers / 'aarch64-linux-android', '-isystem', headers]
    cpp = [] if not headers else ['-nostdinc++', '-I', headers / 'c++/v1']
    if stream:
        strict += ['-DQPH_DK_STREAM=1']
    subprocess.run(cc + strict + include + ['-Wno-unused-command-line-argument', '-std=c11',
                   '-D_GNU_SOURCE', '-c', HERE / 'dk_engine_paths.c', '-o', work / 'paths.o'], check=True)
    exe = work / (INPUT if stream else WORKER)
    source = HERE / ('dk_stream.cpp' if stream else 'dk_engine_probe.cpp')
    subprocess.run(cc + strict + cpp + include + ['-std=c++17', '-nostdlib++', '-fexceptions',
                   source, work / 'paths.o', '-L', work / 'libs', '-lc++_shared',
                   '-ldl', '-lm', '-pie', '-Wl,--export-dynamic,-z,defs,-z,relro,-z,now,-z,max-page-size=16384',
                   '-o', exe], check=True)
    return exe


def check_result(code, output):
    steps = [line for line in output.splitlines() if line.startswith(b'QPH_DK ')]
    expected = [b'QPH_DK CPU_READY'] + [b'QPH_DK CPU_LIST'] * 4 + [
        b'QPH_DK INITIALIZED', b'QPH_DK RELEASED']
    if code != 0 or steps != expected:
        raise ValueError(f'DK worker failed (exit {code}, {len(steps)} stages)')
    if output.count(b'Create snpe engine success!') != 4 or output.count(b'Initialize done,') != 4:
        raise ValueError('Missing four completed vendor model initialization reports')


def check_inference(code, output):
    # Consume only the synthetic aggregates written by this worker. Never
    # reproduce raw vendor logs or consider a queued job a finished result.
    steps = [line for line in output.splitlines() if line.startswith(b'QPH_DK ')]
    expected = [b'QPH_DK CPU_READY'] + [b'QPH_DK CPU_LIST'] * 4 + [b'QPH_DK INITIALIZED']
    for mode in (0, 1):
        if mode:
            expected.append(b'QPH_DK CPU_LIST')
        expected.extend(f'QPH_DK RESULT {mode} {i} '.encode() for i in range(1, 9))
    expected.extend((b'QPH_DK EXECUTED 16', b'QPH_DK RELEASED'))
    if code or len(steps) != len(expected) or output.count(b'Create snpe engine success!') != 5 or (
            output.count(b'Initialize done,') != 5):
        raise ValueError(f'DK inference incomplete (exit {code}, {len(steps)} stages)')
    scores = []
    for line, prefix in zip(steps, expected):
        if prefix.startswith(b'QPH_DK RESULT '):
            raw = line[len(prefix):]
            if not line.startswith(prefix) or not re.fullmatch(rb'-?[0-9]{1,5}\.[0-9]{12}', raw):
                raise ValueError('DK inference returned invalid summary')
            value = float(raw)
            if abs(value) > 23439:  # All 216 rotation entries are bounded by 1 + 1e-4.
                raise ValueError('DK inference summary out of range')
            scores.append(value)
        elif line != prefix:
            raise ValueError('DK inference unexpected stage')
    return scores


def compare_inference(control, repeat, changed):
    if any(len(batch) != 16 for batch in (control, repeat, changed)):
        raise ValueError('Expected 8 synthetic frames in each mode')
    for i, (a, b, c) in enumerate(zip(control, repeat, changed)):
        if abs(a-b) > 1e-6:
            raise ValueError('Fixed DK sequence not reproducible')
        if i % 8 < 4:
            if abs(a-c) > 1e-6:
                raise ValueError('DK result changed before changed input')
        elif abs(a-c) < 1e-3:
            raise ValueError('No measurable DK response to changed input')


def sensor_vectors(work):
    """Generate a fixed sequence with the same Java code used in the APK."""
    root = HERE.parent
    src = root / 'swift/src/dev/qph/swift'
    classes = work / 'classes'
    classes.mkdir()
    subprocess.run(['javac', '--release', '8', '-d', classes,
                    *(src / (name+'.java') for name in ('DkImu', 'DkFactory', 'DkClock', 'DkSensorInput')),
                    root / 'tests/DkSensorVectors.java'], check=True, timeout=60)
    data = subprocess.run(['java', '-cp', classes, 'dev.qph.swift.DkSensorVectors'],
                          capture_output=True, check=True, timeout=30).stdout
    if len(data) != 3*288 + 2000*96:
        raise ValueError('Invalid synthetic DK byte count')
    return data


def check_sensors(code, output):
    steps = [line for line in output.splitlines() if line.startswith(b'QPH_DK ')]
    expected = [b'QPH_DK CPU_READY'] + [b'QPH_DK CPU_LIST'] * 4 + [
        b'QPH_DK INITIALIZED', b'QPH_DK INPUT 2000 RESET 1 REJECTED 1',
        b'QPH_DK UNASSIGNED 24 EXECUTED 0', b'QPH_DK CAPTURE 30 99 100 101 STATIC_REJECTED',
        b'QPH_DK REJECTED_WITH_DATA', b'QPH_DK DETACHED 2', b'QPH_DK RELEASED']
    if code or steps != expected or output.count(b'Create snpe engine success!') != 4 or (
            output.count(b'Initialize done,') != 4):
        raise ValueError(f'DK sensor experiment failed (exit {code}, {len(steps)} stages)')


def run(work, exe, linker, option=None, payload=None):
    env = test_environment(work / 'libs')
    # Native workers do not need access to the build environment.
    with tempfile.TemporaryDirectory(dir=work) as temp:
        cwd = Path(temp)
        (cwd / 'models').symlink_to(work / 'models', target_is_directory=True)
        logs = cwd / 'logs'
        logs.mkdir()
        args = [linker, exe] + ([option] if option else [])
        if (option == '--sensors') != (payload is not None):
            raise ValueError('Only the sensor test takes synthetic input')
        result = subprocess.run(args, cwd=cwd, env={'LD_LIBRARY_PATH': env['LD_LIBRARY_PATH'],
                                'HOME': str(logs), 'TMPDIR': str(logs)}, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, timeout=35, input=payload)
        if option == '--sensors':
            return check_sensors(result.returncode, result.stdout)
        if option:
            return check_inference(result.returncode, result.stdout)
        check_result(result.returncode, result.stdout)


def stream_checks(work, exe, linker, vectors):
    """Exercise the production protocol without exporting its synthetic values."""
    header = b'QDK2'+vectors[:576]
    first, second = vectors[576:672], vectors[672:768]
    pair = b'\x01'+first+b'\x02'+second
    burst = b''.join(b'\x01'+vectors[576+192*i:672+192*i]+
                     b'\x02'+vectors[672+192*i:768+192*i] for i in range(500))
    broken = bytearray(first)
    struct.pack_into('<d', broken, 16, float('nan'))
    cases = [(header+burst+b'\0', 0, b'p'+b'AB'*500+b'~'),
             (header+pair+b'\x32\x32\0', 0, b'pABee~'),
             (header+pair+b'\x32'+pair, 26, b'pABe'),
             (header+pair+b'\x31'+bytes(536)+b'\x30'+bytes(536)+b'\0', 0, b'pABbb~'),
             (header+b'\x31'+bytes(535), 38, b'p'),
             (header+b'\x30'+bytes(535), 38, b'p'),
             (header+b'\0', 0, b'p~'), (header+pair+pair, 26, b'pAB'),
             (header[:40], 10, b''), (b'BAD!'+header[4:], 10, b''),
             (b'QDK2'+bytes(576), 10, b''), (header+b'\xff', 25, b'p'),
             (header+b'\x01'+first[:-1], 26, b'p'),
             (header+b'\x01'+bytes(broken), 26, b'p'),
             (header+b'\x01'+struct.pack('<q', 0)+first[8:], 26, b'p'),
             (header+b'\x01'+first[:8]+struct.pack('<q', 1)+first[16:], 26, b'p'),
             (header, 24, b'p')]
    # Match the two independent SW097 optional banks byte for byte.
    marker = struct.pack('<Q', 0xffffffffe0000000)
    for slots in ((0,), (1,), (0,1)):
        sw = bytearray(header)
        for slot in slots:
            start = 4 + slot*288 + 24*8
            sw[start:start+96] = marker*12
        cases.append((sw+pair+b'\0', 0, b'pAB~'))
    for offset, value in ((0,marker),(0,bytes(96)),(288+96,bytes(96)),(192,bytes(8)),
                          (200,struct.pack('<d',float('nan'))),(288+280,bytes(8))):
        invalid = sw.copy()
        invalid[4+offset:4+offset+len(value)] = value
        cases.append((invalid,10,b''))
    env = {'LD_LIBRARY_PATH': test_environment(work/'libs')['LD_LIBRARY_PATH']}
    warning = b'linker: Warning: failed to find generated linker configuration from "/linkerconfig/ld.config.txt"'
    allowed = {warning, b'WARNING: '+warning}
    for payload, status, replies in cases:
        result = subprocess.run([linker, exe], cwd=work, env=env, input=payload,
                                capture_output=True, timeout=35)
        if (result.returncode != status or result.stdout != replies or
                any(line not in allowed for line in result.stderr.splitlines())):
            raise ValueError(f'DK pipe experiment failed (exit {result.returncode}, '
                             f'{len(result.stdout)} acknowledgements)')
    return len(cases)


def stream_owner(work, linker):
    """Run the app's real Java owner against fresh Android ARM64 children."""
    root = HERE.parent
    src = root/'swift/src/dev/qph/swift'
    q = Path(os.environ.get('QTOOLS', '/tmp/qph')).resolve()
    android = Path(os.environ.get('ANDROID_JAR', q/'android.jar'))
    classes = work/'pipeline-classes'
    classes.mkdir(exist_ok=True)
    subprocess.run(['javac', '--release', '8', '-encoding', 'UTF-8', '-cp', android, '-d', classes,
                    *(src/(name+'.java') for name in ('DkImu','DkFactory','DkSensorInput','DkCadence',
                                                      'DkClock','DkClockStats','DkCaptureStats',
                                                      'DkPipeline','DkRuntime','SwiftSettings')),
                    root/'tests/DkImuTest.java',root/'tests/DkPipelineTest.java',
                    root/'tests/DkCalibrationPipelineTest.java'], check=True, timeout=60)
    manifest = work/'runtime.sha256'
    manifest.write_bytes(runtime_manifest({RUNTIME+name:(work/name).read_bytes()
                                          for name in [*assets(),INPUT]}))
    subprocess.run(['java', '-ea', '-cp', str(classes)+os.pathsep+str(android),
                    'dev.qph.swift.DkPipelineTest',linker,work,
                    test_environment(work/'libs')['LD_LIBRARY_PATH'],manifest], check=True, timeout=90)
    subprocess.run(['java', '-ea', '-cp', str(classes)+os.pathsep+str(android),
                    'dev.qph.swift.DkCalibrationPipelineTest',linker,work,
                    test_environment(work/'libs')['LD_LIBRARY_PATH']], check=True, timeout=90)


def calibration_controller(work,compiler,headers,linker):
    include=[] if not headers else ['-nostdinc++','-I',headers/'c++/v1',
        '-isystem',headers/'aarch64-linux-android','-isystem',headers]
    cases={'DkCalibration': b'PASS DK wearing controller with test substitutes: ordered stages, both records, vendor masks, roles and head bounds\n',
           'DkSupport': b'PASS DK contact, reversed slots, squat, lift, landing, double release, segment lengths and resets\n',
           'DkBody': b'PASS DK body matching, space changes, single observation, measured-frame derivatives\n'}
    for name,expected in cases.items():
        exe=work/(name+'-test')
        subprocess.run(shlex.split(compiler)+['-std=c++17','-O2','-Wall','-Wextra','-Werror','-UNDEBUG',
            *include,'-I',HERE,HERE.parent/'tests'/(name+'.cpp'),'-nostdlib++','-L',work/'libs',
            '-lc++_shared','-ldl','-lm','-Wl,--export-dynamic','-o',exe],check=True,timeout=60)
        result=subprocess.run([linker,exe],env={'LD_LIBRARY_PATH':test_environment(work/'libs')['LD_LIBRARY_PATH']},
            capture_output=True,timeout=20,check=True)
        if result.stdout!=expected:raise ValueError(name+' controller test failed')
        print(expected.decode().strip(),flush=True)


def main():
    q = Path(os.environ.get('QTOOLS', '/tmp/qph')).resolve()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('image', type=Path, nargs='?')
    parser.add_argument('--module', type=Path, help='reuse verified DK files from a Magisk ZIP')
    parser.add_argument('--apk', type=Path, default=q / 'PvrSwift.apk')
    parser.add_argument('--cc', default=os.getenv('QPH_CC', 'aarch64-linux-android34-clang'))
    parser.add_argument('--include', type=Path, default=os.getenv('QPH_NDK_INCLUDE'))
    parser.add_argument('--linker', type=Path, default=Path('/system/bin/linker64'))
    parser.add_argument('--verify-only', action='store_true', help='only check hashes, no vendor code')
    parser.add_argument('--vectors', action='store_true', help='also check Neo3 DK decoder with Unicorn')
    parser.add_argument('--sensors', action='store_true',
                        help='feed a synthetic two-link sequence from the Java decoder, includes a disconnect')
    parser.add_argument('--inference', action='store_true',
                        help='test both original runners on two control sequences and one changed input')
    parser.add_argument('--stream', action='store_true',
                        help='test the production sensor pipe and Java lifecycle with synthetic input')
    parser.add_argument('--repeat', type=int, choices=range(1, 6), default=1)
    args = parser.parse_args()
    if bool(args.module) == bool(args.image) or (args.vectors and not args.image):
        parser.error('provide one local image or --module, vectors require the image')
    if args.verify_only and (args.vectors or args.inference or args.sensors or args.stream or args.repeat != 1):
        parser.error('--verify-only cannot be combined with execution options')
    with tempfile.TemporaryDirectory(prefix='qph-dk-engine-') as tmp:
        work = Path(tmp).resolve()
        pinned = (extract(args.image, args.apk, work) if args.image else
                  unpack_assets(args.module, work))
        print('PASS 4 DK libraries, 8 unmodified model files and original APK C++ runtime', flush=True)
        if args.verify_only:
            return
        if args.vectors:
            for script in ('dk_input_verify.py', 'dk_clock_verify.py', 'dk_head_verify.py', 'dk_calibration_verify.py'):
                subprocess.run([sys.executable, '-B', HERE / script, work / 'reference' / SERVICE],
                               check=True, timeout=90)
        exe = build(work, args.cc, args.include)
        if args.module:
            with zipfile.ZipFile(args.module) as archive:
                key = KIT+WORKER
                if (archive.namelist().count(key)!=1 or archive.getinfo(key).file_size!=exe.stat().st_size
                        or archive.read(key)!=exe.read_bytes()):
                    raise ValueError('Worker differs from the local build, check toolchain')
        process = build(work, args.cc, args.include, stream=True) if args.stream else None
        if args.stream:calibration_controller(work,args.cc,args.include,args.linker)
        if args.module and args.stream:
            with zipfile.ZipFile(args.module) as archive:
                key = RUNTIME+INPUT
                if archive.namelist().count(key)!=1 or archive.read(key)!=process.read_bytes():
                    raise ValueError('Input worker differs from the local build, check toolchain')
        vectors = sensor_vectors(work) if args.sensors or args.stream else None

        def checked_run(option=None):
            result = run(work, exe, args.linker, option, vectors if option == '--sensors' else None)
            for path, expected in pinned.items():
                verify(path, expected)
            return result
        for i in range(args.repeat):
            if args.sensors:
                checked_run('--sensors')
                print(f'PASS DK input experiment {i+1}: 2000 Java to ARM64 updates, clock wrap, '
                      'one-link reset and reload, 30/99/100/101 capture boundaries, static input rejected, '
                      '24 empty roles before calibration, nonempty role 0 after failure, clean release', flush=True)
            if args.inference:
                compare_inference(checked_run('--control'), checked_run('--control'), checked_run('--changed'))
                print(f'PASS DK CPU experiment {i+1}: 48 SNPE completions, both modes, 24 rotations per frame, '
                      'timestamps and response to one changed input, files unchanged', flush=True)
            elif not args.sensors and not args.stream:
                checked_run()
                print(f'PASS DK CPU process {i+1}: 4 engine starts, algInit and algRelease, inputs unchanged')
            if args.stream:
                checked = stream_checks(work, process, args.linker, vectors)
                stream_owner(work, args.linker)
                for path, expected in pinned.items():
                    verify(path, expected)
                print(f'PASS DK pipe experiment {i+1}: 1000 updates, {checked} protocol cases, '
                      'Java owner, cancellation, replacement, failure and deadlines', flush=True)
    print('No live tracker, wear calibration, headset sync or game pose tested.')


if __name__ == '__main__':
    main()
