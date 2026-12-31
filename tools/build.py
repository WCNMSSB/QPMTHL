"""Build the Quest 3 Magisk overlay from local user APK and firmware."""
import argparse,hashlib,os,shlex,shutil,struct,subprocess,sys,tempfile,zipfile,secrets
from pathlib import Path
from swift import extract
import connect_font, connect_inputs
ROOT=Path(__file__).resolve().parent.parent
os.chdir(ROOT)
sys.path.insert(0,str(ROOT))
from native import dk_engine_verify as dk_engine
from native.swift_xr import AAR_SHA,IL2CPP,PLUGINS,plugin_module
Q=Path(os.environ.get('QTOOLS','/tmp/qph')).resolve()
Q.mkdir(exist_ok=True,parents=True)
ANDROID=Path(os.environ.get('ANDROID_JAR',Q/'android.jar'))
R8=Path(os.environ.get('R8_JAR',Q/'r8'))
MODULE='QPH-Quest3-0.2.33-experimental'
PACKAGES={'QPHConnect':'com.picovr.picostreamassistant','QPHTracker':'com.pvr.swift'}
# Android can prefer a /data/app update over an older system copy. Only a
# build signed with this published certificate can supersede the exact
# 0.2.15 to 0.2.31 test installs. A fresh local key keeps the ordinary conflict guard.
PREVIOUS_CERT='c7453b5cbed6504bcefe8da5c2a95d1adb08cc07e3a97b218dfe2d5ab72dfdce'
def run(*args,**kw):subprocess.run(args,check=True,**kw)
def sha(data):return hashlib.sha256(data).hexdigest()
def checked(path,h):
    data=path.read_bytes()
    if sha(data)!=h:raise ValueError('unexpected input '+str(path))
    return data

def entry(z,name,data,store=False,mode=0o644):
    info=zipfile.ZipInfo(name,(2026,1,1,0,0,0));info.external_attr=(0o100000|mode)<<16
    if store:
        align=16384 if name.endswith('.so') else 4
        offset=z.fp.tell()+30+len(name.encode())
        pad=(-offset-6)%align
        info.extra=struct.pack('<HHH',0xd935,pad+2,align)+bytes(pad)
    z.writestr(info,data,zipfile.ZIP_STORED if store else zipfile.ZIP_DEFLATED,compresslevel=6)

def sign(unsigned,target):
    folder=Path(os.environ.get('QPH_SIGNING',Path.home()/'.local/share/qph-signing'))
    folder.mkdir(mode=0o700,parents=True,exist_ok=True)
    ks=folder/'local.p12'
    pw=folder/'password'
    if not ks.exists() and not pw.exists():
        with os.fdopen(os.open(pw,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600),'w') as f:
            f.write(secrets.token_hex(32)+'\n')
        run('keytool','-genkeypair','-storetype','PKCS12','-keystore',ks,'-alias','qph','-keyalg','RSA',
            '-keysize','3072','-validity','10000','-storepass:file',pw,'-dname','CN=周-zhou Local Development')
        ks.chmod(0o600)
    signer=shlex.split(os.environ.get('APKSIGNER','apksigner'))
    run(*signer,'sign','--ks',ks,'--ks-key-alias','qph','--ks-pass','file:'+str(pw),
        '--v1-signing-enabled','false','--v2-signing-enabled','true','--v3-signing-enabled','true',
        '--v4-signing-enabled','false','--out',target,unsigned)
    report=subprocess.check_output([*signer,'verify','--verbose','--print-certs',target],text=True)
    digests=[line.split(': ',1)[1] for line in report.splitlines()
             if line.startswith('Signer #') and ' certificate SHA-256 digest: ' in line]
    if len(digests)!=1:raise ValueError('Expected a single APK signer')
    run('zipalign','-c','4',target)
    return digests[0]

def connect(work,apk):
    if apk!=connect_inputs.resources(): raise ValueError('Unexpected Connect resource path')
    checked(Q/'xr',AAR_SHA)
    with zipfile.ZipFile(Q/'xr') as aar:
        standard=aar.read('jni/arm64-v8a/libopenxr_loader.so')
        lic=aar.read('META-INF/LICENSE')
    res=work/'manifest.apk'
    run('aapt2','link','--manifest','manifests/connect/AndroidManifest.xml','-I',ANDROID,'-I',apk,'-o',res)
    with zipfile.ZipFile(res) as z: xml=z.read('AndroidManifest.xml')
    changes={'AndroidManifest.xml':xml,'classes.dex':(Q/'connectdex/classes.dex').read_bytes(),
             'classes2.dex':(Q/'connectdex/classes2.dex').read_bytes(),
             'lib/arm64-v8a/libpico_openxr_loader.so':(Q/'libpico_openxr_loader.so').read_bytes(),
             'lib/arm64-v8a/libopenxr_loader.so':standard,'assets/qph/openxr-license.txt':lic}
    with zipfile.ZipFile(apk) as source,zipfile.ZipFile(work/'QPHConnect.apk','w') as out:
        connect_font.checked(source.read(connect_font.ICON),connect_font.ICON_SHA,connect_font.ICON)
        changes[connect_font.SERVER]=connect_font.redirect(source.read(connect_font.SERVER))
        for old in source.infolist():
            name=old.filename
            if name in changes or name.startswith('assets/dexopt/') or old.is_dir():continue
            if name.startswith('META-INF/') and name.upper().endswith(('.RSA','.DSA','.EC','.SF','MANIFEST.MF')):continue
            entry(out,name,source.read(old),old.compress_type==0 or name.endswith('.so'))
        for name,data in changes.items():entry(out,name,data,True)
    return lic

def tracker(work,swift,kit):
    base=work/'swift-manifest.apk'
    run('aapt2','link','--manifest','manifests/swift/AndroidManifest.xml','-I',ANDROID,'-I',swift,'-o',base)
    with zipfile.ZipFile(base) as z: xml=z.read('AndroidManifest.xml')
    changes={'AndroidManifest.xml':xml,'classes.dex':(Q/'swiftdex/classes.dex').read_bytes(),
             'classes2.dex':(Q/'swiftdex/classes2.dex').read_bytes(),
             'lib/arm64-v8a/libqph_swift_probe.so':(Q/'libqph_swift_probe.so').read_bytes(),
             'assets/qph/dk-runtime.sha256':dk_engine.runtime_manifest(kit)}
    pose=Q/'pose'
    with zipfile.ZipFile(Q/'xr') as aar:
        changes['lib/arm64-v8a/libopenxr_loader.so']=aar.read('jni/arm64-v8a/libopenxr_loader.so')
        changes['assets/qph/openxr-license.txt']=aar.read('META-INF/LICENSE')
    for name in PLUGINS:
        changes['lib/arm64-v8a/'+name]=(Q/name).read_bytes()
    # No system-wide shared libraries or changes to the Quest linker configuration.
    with zipfile.ZipFile(swift) as source,zipfile.ZipFile(work/'QPHTracker.apk','w') as out:
        changes[IL2CPP]=plugin_module(source.read(IL2CPP))
        for old in source.infolist():
            name=old.filename
            if name in changes or name.startswith('assets/dexopt/') or old.is_dir():continue
            if name.startswith('META-INF/') and name.upper().endswith(('.RSA','.DSA','.EC','.SF','MANIFEST.MF')):continue
            entry(out,name,source.read(old),old.compress_type==0 or name.endswith('.so'))
        for name,data in changes.items():entry(out,name,data,True)
        for line in Path('tools/pose.sha256').read_text().splitlines():
            digest,name=line.split()
            output=('lib/arm64-v8a/' if name.endswith('.so') else 'assets/')+name
            if output in out.namelist():raise ValueError('duplicate: '+output)
            entry(out,output,checked(pose/name,digest),True)

def pack(work,lic,ota,kit):
    files={p.relative_to('module').as_posix():p.read_bytes() for p in Path('module').rglob('*') if p.is_file()}
    files[connect_font.FONT_ENTRY]=connect_font.extract_font(ota)
    # Only the tracker can start the live input worker. The independent
    # synthetic probe remains outside the mounted application tree.
    files.update(kit)
    files['LICENSE-OpenXR.txt']=lic
    files['LICENSE-Khronos.txt']=Path('native/openxr/LICENSE.txt').read_bytes()
    signers=set()
    for name,pkg in PACKAGES.items():
        out=Q/(name+'.apk')
        signers.add(sign(work/(name+'.apk'),out))
        info=subprocess.check_output(['aapt','dump','badging',out],text=True)
        assert f"package: name='{pkg}'" in info
        print(info.splitlines()[0])
        files[f'system/app/{name}/{name}.apk']=out.read_bytes()
    if len(signers)!=1:raise ValueError('The two APKs must share a signer')
    if signers=={PREVIOUS_CERT}:
        files['customize.sh']=files['customize.sh'].replace(b'allow_qph_updates=false',b'allow_qph_updates=true')
    files['checksums.txt']=''.join(sha(b)+'  '+n+'\n' for n,b in sorted(files.items()) if n.startswith(('system/',dk_engine.KIT))).encode()
    dest=Path('dist');dest.mkdir(exist_ok=True)
    target=dest/(MODULE+'.zip')
    with zipfile.ZipFile(target,'w') as z:
        for name,data in sorted(files.items()):
            executable=name.endswith(('.sh','update-binary')) or name==dk_engine.RUNTIME+dk_engine.INPUT
            entry(z,name,data,False,0o755 if executable else 0o644)
    print(sha(target.read_bytes()),target,flush=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--cc',default=os.environ.get('QPH_CC','aarch64-linux-android34-clang'))
    parser.add_argument('--include',default=os.environ.get('QPH_NDK_INCLUDE'))
    parser.add_argument('--reuse-compiled',action='store_true',help='reuse validated local Connect dex and native libraries')
    group=parser.add_mutually_exclusive_group()
    group.add_argument('--neo-system', type=Path, help='local Neo3 5.13.7 system ext4 image')
    group.add_argument('--neo-kit', type=Path, help='reuse pinned data only from a DK-enabled module')
    args=parser.parse_args()
    if not args.neo_system and not args.neo_kit:
        if os.getenv('QPH_NEO_SYSTEM'):
            args.neo_system=Path(os.environ['QPH_NEO_SYSTEM'])
        elif os.getenv('QPH_NEO_KIT'):
            args.neo_kit=Path(os.environ['QPH_NEO_KIT'])
        elif (Path('dist')/(MODULE+'.zip')).is_file():
            args.neo_kit=Path('dist')/(MODULE+'.zip')
        else:
            parser.error('Provide --neo-system IMAGE or --neo-kit MODULE for DK assets')
    swift=Q/'PvrSwift.apk'
    ota=next(Path().glob('5.15.4-*.zip'),Path('missing-ota'))
    extract(ota,swift)
    with tempfile.TemporaryDirectory() as temp:
        kit=dk_engine.collect(args.neo_system,args.neo_kit,swift,Path(temp).resolve(),args.cc,
                              Path(args.include) if args.include else None)
    if not all((Q/'pose'/line.split()[1]).is_file() for line in Path('tools/pose.sha256').read_text().splitlines()):
        run(sys.executable,'tools/pico_stack.py',ota,Q/'pose','--swift',swift)
    apk=connect_inputs.resources()
    if not args.reuse_compiled:
        with connect_inputs.code_archive(apk) as code:
            run(sys.executable,'connect/build.py',code,Q/'connectdex')
        opts=['--cc',args.cc]+(['--include',args.include] if args.include else [])
        run(sys.executable,'native/build.py',*opts,'--output',Q/'libpico_openxr_loader.so')
        run(sys.executable,'native/swift_probe.py',*opts)
        run(sys.executable,'native/swift_xr.py',*opts)
    run(sys.executable,'swift/build.py',swift,Q/'swiftdex')
    with tempfile.TemporaryDirectory() as d:
        work=Path(d);lic=connect(work,apk)
        tracker(work,swift,kit)
        pack(work,lic,ota,kit)
