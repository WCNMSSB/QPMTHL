"""Offline DK 1.0 click-through check using the two APKs and the module worker.

Requires the Android arm64 linker on the build host. Never connects to a
device, starts a desktop streamer or opens a network socket.
"""
import argparse
from pathlib import Path
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from native import dk_engine_verify as dk, swift_xr
from tools import connect_font
from connect.build import classpath, R8

TEST = ROOT/'tests/dk_full'
Q = Path(os.getenv('QTOOLS','/tmp/qph')).resolve()
LINKER = '/system/bin/linker64'
ROUTES = {'window': 10, 'connect': 40, 'direct': 11, 'fallback': 10, 'travel': 10, 'sw097': 80}
LAUNCHERS = {'QPHConnect': 'com.picovr.picostreamassistant.ui.MainActivity',
             'QPHTracker': 'com.pvr.swift.MainActivity'}


def default_module():
    version, = [s.split('=', 1)[1] for s in (ROOT/'module/module.prop').read_text().splitlines()
                if s.startswith('version=')]
    return ROOT/'dist'/('QPH-Quest3-'+version+'.zip')


def unpack(archive, folder, work):
    """Read only the two launchers, signed asset index and known DK files."""
    runtime = folder/dk.RUNTIME
    runtime.mkdir(parents=True)
    dk.unpack_assets(archive, runtime)
    rebuilt = work/'rebuilt'
    rebuilt.mkdir()
    (rebuilt/'libs').symlink_to(runtime/'libs', target_is_directory=True)
    include = os.getenv('QPH_NDK_INCLUDE')
    cc = os.getenv('QPH_CC', 'aarch64-linux-android34-clang')
    worker = dk.build(rebuilt, cc, Path(include) if include else None, stream=True)
    sign = shlex.split(os.getenv('APKSIGNER', 'apksigner'))
    certs = []
    with zipfile.ZipFile(archive) as z:
        if len(set(z.namelist())) != len(z.namelist()):
            raise ValueError('Duplicate module entry')
        if z.read(dk.RUNTIME+dk.INPUT) != worker.read_bytes():
            raise ValueError('The module worker differs from a clean source build')
        z.extract(dk.RUNTIME+dk.INPUT, folder)
        for tag, main in LAUNCHERS.items():
            apk = Path(z.extract('system/app/'+tag+'/'+tag+'.apk', folder))
            info = subprocess.check_output([*sign, 'verify', '--print-certs', apk], text=True)
            digest, = [s.split(': ', 1)[1] for s in info.splitlines()
                       if s.startswith('Signer #') and ' certificate SHA-256 digest: ' in s]
            certs.append(digest)
            manifest = subprocess.check_output(['aapt', 'dump', 'badging', apk], text=True)
            if "launchable-activity: name='"+main+"'" not in manifest:
                raise ValueError('Launcher changed in '+tag)
            if tag == 'QPHTracker':
                files = {dk.RUNTIME+n: (runtime/n).read_bytes() for n in [*dk.assets(), dk.INPUT]}
                with zipfile.ZipFile(apk) as tracker:
                    if tracker.read('assets/qph/dk-runtime.sha256') != dk.runtime_manifest(files):
                        raise ValueError('DK asset index differs from signed tracker APK')
    if len(set(certs)) != 1:
        raise ValueError('The two apps must share one certificate')
    adapter = rebuilt/'libpico_openxr_loader.so'
    opts = ['--include', include] if include else []
    subprocess.run([sys.executable, '-B', ROOT/'native/build.py', '--cc', cc, *opts,
                    '--output', adapter], check=True)
    with zipfile.ZipFile(folder/'system/app/QPHConnect/QPHConnect.apk') as connect:
        if connect.read('lib/arm64-v8a/'+adapter.name) != adapter.read_bytes():
            raise ValueError('Connect adapter differs from a clean source build')
    print('PASS both signed launchers, same certificate, DK inputs, worker and XR adapter', flush=True)

def build_adapter(folder, work):
    work.mkdir(exist_ok=True, parents=True)
    native=ROOT/'native'
    connect=folder/'system/app/QPHConnect/QPHConnect.apk'
    cc=shlex.split(os.getenv('QPH_CC','aarch64-linux-android34-clang'))
    cc+=['-std=c11','-O2','-Wall','-Wextra','-Werror','-I',native]
    if os.getenv('QPH_NDK_INCLUDE'):
        inc=Path(os.environ['QPH_NDK_INCLUDE'])
        cc+=['-isystem',inc/'aarch64-linux-android','-isystem',inc]
    adapter='libpico_openxr_loader.so'
    with zipfile.ZipFile(connect) as apk:
        connect_font.checked(apk.read(connect_font.SERVER),connect_font.PATCHED_SHA,connect_font.SERVER)
        (work/adapter).write_bytes(apk.read('lib/arm64-v8a/'+adapter))
    subprocess.run(cc+['-shared','-fPIC',native/'test_loader.c','-Wl,-soname,libopenxr_loader.so',
                       '-o',work/'libopenxr_loader.so'],check=True)
    exe=work/'adapter'
    subprocess.run(cc+['-fPIE','-pie',TEST/'Adapter.c','-L',work,'-lpico_openxr_loader',
                       '-ldl','-lm','-o',exe],check=True)
    path=dk.test_environment(os.pathsep.join([str(work),str(connect)+'!/lib/arm64-v8a']))['LD_LIBRARY_PATH']
    # The normal tracker dialog has its own loader and XR session. Do not
    # accidentally give it Connect's fixture or an existing game session.
    window=work/'window'
    window.mkdir()
    tracker=folder/'system/app/QPHTracker/QPHTracker.apk'
    with zipfile.ZipFile(tracker) as apk, zipfile.ZipFile(Q/'xr') as aar:
        swift_xr.verified((Q/'xr').read_bytes(), swift_xr.AAR_SHA)
        (window/'openxr_platform.h').write_bytes(aar.read('prefab/modules/headers/include/openxr/openxr_platform.h'))
        for lib in ('libopenxr_loader.so','libqph_calibration.so'):
            raw=apk.read('lib/arm64-v8a/'+lib)
            expected=aar.read('jni/arm64-v8a/'+lib) if lib=='libopenxr_loader.so' else (Q/lib).read_bytes()
            if raw!=expected:
                raise ValueError('Window JNI or loader differs from the built tracker')
            (window/lib).write_bytes(raw)
    binary=window/'runtime'
    subprocess.run(cc+['-I',native/'openxr','-I',window,'-fPIE','-pie',TEST/'Window.c',
                       '-Wl,--export-dynamic','-ldl','-o',binary],check=True)
    # Only forward JNI calls across the Linux JVM / Android ABI boundary.
    # Both real bridge classes run unchanged. No Java head or body substitute.
    host=work/'host'
    host.mkdir()
    include=Path(shutil.which('javac')).resolve().parent.parent/'include'
    bridge=host/'libpico_openxr_loader.so'
    subprocess.run(shlex.split(os.getenv('HOST_CC','cc'))+
                   ['-std=c11','-O2','-Wall','-Wextra','-Werror','-I',include,'-I',include/'linux',
                    '-shared','-fPIC',TEST/'Host.c','-o',bridge],check=True)
    (host/'libqph_calibration.so').symlink_to(bridge.name)
    return exe,path,binary,dk.test_environment(window)['LD_LIBRARY_PATH']

def compile_java(work, folder):
    """Exercise only bridge classes that yield the installed secondary DEX."""
    android = Path(os.getenv('ANDROID_JAR', Q/'android.jar'))
    mocks, classes, api = (work/n for n in ('ui', 'classes', 'api'))
    for directory in (mocks, classes, api):
        directory.mkdir()

    def javac(to, cp, files):
        subprocess.run(['javac', '--release', '17' if to == mocks else '8', '-encoding', 'UTF-8',
                        '-cp', cp, '-d', to, *files], cwd=ROOT, check=True)

    javac(api, android, sorted((ROOT/'swift/compile-only').rglob('*.java')))
    javac(classes, os.pathsep.join(map(str, (android, api))), sorted((ROOT/'swift/src').rglob('*.java')))
    javac(classes, android, ['connect/'+name+'.java' for name in
                             ('QuestCompat', 'DkSession', 'BodyState', 'PromptWindow')])
    for tag, group in [('QPHConnect', 'connect'), ('QPHTracker', 'swift')]:
        dex = work/('check-'+group)
        dex.mkdir()
        extra = ['--classpath', api] if group == 'swift' else []
        subprocess.run(['java', '-Xmx512m', '-cp', R8, 'com.android.tools.r8.D8', '--release',
                        '--min-api', '29', '--lib', android, *extra, '--output', dex,
                        *sorted((classes/'dev/qph'/group).rglob('*.class'))], check=True)
        with zipfile.ZipFile(folder/'system/app'/tag/(tag+'.apk')) as apk:
            if apk.read('classes2.dex') != (dex/'classes.dex').read_bytes():
                raise ValueError(tag+' bridge differs from signed module. Rebuild the package first.')
    print('PASS both secondary DEX files reproduce from the exercised Java classes', flush=True)
    paths = os.pathsep.join(map(str,(classes,api,android,classpath())))
    files=[]
    for group in ['dk_gatt','dk_session','dk_calibration_ui']:
        for f in sorted((ROOT/'tests'/group).rglob('*.java')):
            rel=f.relative_to(ROOT/'tests'/group)
            if (TEST/rel).exists(): continue
            if group=='dk_gatt' and f.name!='Message.java' and (str(rel).startswith('android/') or f.name=='PeripheralDevice.java'):
                files.append(f)
            if group=='dk_session' and f.name in ['PackageManager.java','Message.java','Bundle.java']:
                files.append(f)
            if group=='dk_calibration_ui' and str(rel).startswith('android/'):
                files.append(f)
    javac(mocks,paths,[*files,'tests/v2/android/os/IBinder.java','tests/v2/android/content/ComponentName.java',
        'tests/v2/android/content/BroadcastReceiver.java',*sorted(TEST.rglob('*.java'))])
    manager=mocks/'com/pvr/swift/util/CalibrateManager.class'
    data=manager.read_bytes()
    assert data.count(b'showCalibrateDialog$lambda_2')==1
    manager.write_bytes(data.replace(b'showCalibrateDialog$lambda_2',b'showCalibrateDialog$lambda-2'))
    return str(mocks)+os.pathsep+paths

def exercise(folder,work,cp,exe,path,window,window_path,hz,route,pc_driver=None):
    runtime=folder/dk.RUNTIME
    (runtime/dk.INPUT).chmod(0o755)
    env=dk.test_environment(runtime/'libs')['LD_LIBRARY_PATH']
    trace = work/(route+'.trace')
    opts = ['-Dqph.capture='+str(trace)] if pc_driver else []
    subprocess.run(['java','-ea',*opts,'-Djava.library.path='+str(work/'host'),'-cp',cp,
                    'dev.qph.swift.OperationTest',LINKER,exe,path,runtime,env,
                    work/('prefs-'+route),str(hz),route,window,window_path],check=True,timeout=140)
    if pc_driver:
        from dk_pc import verify
        verify(pc_driver, trace, hz, route)
        trace.unlink()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--module', type=Path, default=default_module())
    parser.add_argument('--route', choices=ROUTES, help='default: all scenarios')
    parser.add_argument('--pc-driver', type=Path, default=os.getenv('QPH_PC_DRIVER'),
                        help='optional local 10.6.7 openvr_driver/bin/win64 directory')
    args = parser.parse_args()
    if args.pc_driver:
        from dk_driver import Driver
        # Check dependencies and exact input versions before starting calibration.
        Driver(args.pc_driver)
    with tempfile.TemporaryDirectory(prefix='qph-dk-full-') as tmp:
        work = Path(tmp).resolve()
        folder = work/'module'
        unpack(args.module, folder, work)
        binaries = build_adapter(folder, work)
        cp = compile_java(work, folder)
        for route, hz in ROUTES.items():
            if not args.route or args.route == route:
                exercise(folder, work, cp, *binaries, hz, route, args.pc_driver)


if __name__ == '__main__':
    main()
