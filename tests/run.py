"""Host tests, mock Magisk installation and exact packaged APK inspection."""
import hashlib,io,os,re,shlex,struct,subprocess,sys,tempfile,zipfile
from pathlib import Path

ROOT=Path(__file__).resolve().parent.parent
os.chdir(ROOT)
sys.path.insert(0, str(ROOT))
from tools import connect_font, connect_inputs
from native import dk_engine_verify as dk_engine
host=os.environ.get('HOST_CC','cc')
Q=Path(os.environ.get('QTOOLS','/tmp/qph')).resolve()
android=Path(os.environ.get('ANDROID_JAR',Q/'android.jar'))
sign=shlex.split(os.environ.get('APKSIGNER','apksigner'))
def run(*args,**opts):subprocess.run(args,check=True,**opts)
def sha(b):return hashlib.sha256(b).hexdigest()
def text(*args):return subprocess.check_output(args,text=True)

def connect_windows(xml):
    # Inspect the compiled manifest, including the dimension unit (dip, not px).
    ui='com.picovr.picostreamassistant.ui.'
    ds='com.picoxr.streaming.deviceservice.'
    # Both visible Quest windows measured at 200 dpi. Splash opens the desktop.
    frames={ui+'MainActivity':(1443,922),ui+'DesktopActivity':(1935,1200),
            ui+'SplashActivity':(1935,1200)}
    density=200/160
    expected={owner:(w/density,h/density) for owner,(w,h) in frames.items()}
    expected.update({ui+'ControllerRemindActivity':(960,720),
              ds+'ui.activity.SwiftCalibratingTipsActivity':(960,540),
              ds+'ui.activity.StreamAuthorityActivity':(960,640)})
    layouts={}
    resizeable={}
    for part in re.split(r'(?m)^      E: ',xml)[1:]:
        if not part.startswith('activity '):continue
        head=part.split('E: ',1)[0]
        owner=re.search(r'android:name\(0x01010003\)="([^"]+)"',head).group(1)
        resizeable[owner]='android:resizeableActivity(0x010104f6)=(type 0x12)0xffffffff' in head
        sizes=part.split('E: layout ')[1:]
        if sizes:
            assert len(sizes)==1,owner
            layouts[owner]=sizes[0].split('E: ',1)[0]
    assert set(layouts)==set(expected),layouts.keys()
    def dimension(owner,attr,ident):
        m=re.search(rf'android:{attr}\(0x01010{ident}\)=\(type 0x5\)0x([0-9a-fA-F]+)',layouts[owner])
        assert m,(owner,attr)
        data=int(m.group(1),16)
        assert data&0xf==1,(owner,attr,'not dip')
        shift={0:0,1:7,2:15,3:23}[(data>>4)&0xf]
        return (data>>8)/(1<<shift)
    for owner,(width,height) in expected.items():
        for attr,ident,value in [('defaultWidth','4f4',width),('defaultHeight','4f5',height)]:
            # aapt quantizes fractional dp to 1/128 dp.
            actual=dimension(owner,attr,ident)
            assert abs(actual-value)<0.01,(owner,attr)
            if owner in frames:
                assert int(actual*density+0.5)==frames[owner][int(attr=='defaultHeight')],(owner,attr)
        assert resizeable[owner],owner
    assert ds+'StreamingGameActivity' not in layouts
    assert not resizeable[ds+'StreamingGameActivity']
    print('PASS: six per-activity 2D default sizes in explicit dp, reflow enabled, no VR surface size override')

def swift_ui(apk,helper):
    # Resolve the same pinned dexlib2 dependencies used by the patcher.
    sys.path.insert(0,str(ROOT))
    from connect.build import classpath
    cp=classpath()
    with tempfile.TemporaryDirectory() as tmp:
        run('javac','-cp',cp,'-d',tmp,'tests/SwiftUiDexTest.java')
        run('java','-ea','-cp',tmp+os.pathsep+cp,'SwiftUiDexTest',apk)
    resources=text('aapt','dump','resources',apk)
    for ident,label in [(0x7f0c0055,'layout/fragment_cover'),(0x7f0c0064,'layout/fragment_wear_mode'),
                       (0x7f09028c,'id/start_use_swift2'),(0x7f090290,'id/still_use_swift1'),
                       (0x7f0c0056,'layout/fragment_height_oversea'),(0x7f09021a,'id/reel_layout'),
                       (0x7f090364,'id/tv_sure'),(0x7f09029d,'id/swift_avatar_height'),(0x7f0f000a,'raw/foot'),
                       (0x7f090297,'id/swift_adjust_floor'),(0x7f0c005e,'layout/fragment_swift_avatar'),
                       (0x7f09029f,'id/swift_avatar_holder'),(0x7f0800b0,'drawable/breathing_light'),
                       (0x7f09008c,'id/calibrate_stand_guide_text'),(0x7f090093,'id/calibrate_stand_start'),
                (0x7f090092,'id/calibrate_stand_note_img'),(0x7f080082,'drawable/bg_calibrate_button'),
                (0x7f0800c2,'drawable/calibrate_squat_note'),(0x7f0800c3,'drawable/calibrate_stand_note'),
                (0x7f10003c,'string/calibrate_step_1_tips'),(0x7f10003e,'string/calibrate_step_2_tips'),
                (0x7f10004a,'string/calibrate_step_start_btn_text'),
                       (0x7f0c006b,'layout/layout_calibra'),(0x7f0c006c,'layout/layout_controller_check_vst'),
                       (0x7f0c006f,'layout/layout_foot'),(0x7f0c0070,'layout/layout_guide'),
                       (0x7f0c0071,'layout/layout_help_calibra'),(0x7f0c0073,'layout/layout_security'),
                       (0x7f0c0077,'layout/layout_waist_help_vst'),(0x7f0c0078,'layout/layout_waist_settings_vst'),
                       (0x7f0c0079,'layout/layout_waist_vst'),
                       (0x7f1002a5,'string/swift_system_update_content'),
                       (0x7f0c00d0,'layout/osui_transient_notification'),(0x7f070457,'dimen/osui_toast_y_offset')]:
        assert f'spec resource {ident:#x} com.pvr.swift:{label}:' in resources,label
    for ident in (0x7f0c00d0,0x7f070457):
        assert struct.pack('<I',ident) in helper
    assert b'c000_rf01_bv1.0.1_sv5.15.4_202601232111_sparrow_b8046_user' in helper
    assert b'\x065.15.4\0' in helper
    print('PASS: PICO 4 Ultra firmware values, original cover, wear video, height reel and OSUI resources')

def swift_permissions(badging,xml):
    original=Q/'PvrSwift.apk'
    stock=text('aapt','dump','badging',original)
    manifest=text('aapt','dump','xmltree',original,'AndroidManifest.xml')
    for info,tree in [(stock,manifest),(badging,xml)]:
        assert "targetSdkVersion:'29'" in info.splitlines()
        for op in ('READ','WRITE'):
            assert f"uses-permission: name='android.permission.{op}_EXTERNAL_STORAGE'" in info.splitlines()
        application=tree.split('E: application ',1)[1].split('E: ',1)[0]
        assert 'android:requestLegacyExternalStorage(0x01010603)=(type 0x12)0xffffffff' in application
    assert 'android.permission.MANAGE_EXTERNAL_STORAGE' not in xml
    provider,=[block.split('E: ',1)[0] for block in xml.split('E: provider ')[1:]
               if '"dev.qph.swift.SwiftFitProvider"' in block.split('E: ',1)[0]]
    for attr in ('android:authorities(0x01010018)="com.pvr.swift.fit"',
                 'android:exported(0x01010010)=(type 0x12)0x0',
                 'android:grantUriPermissions(0x0101001b)=(type 0x12)0x0'):
        assert attr in provider,attr
    print('PASS: stock storage declarations, target SDK 29 and private Stature provider')

def swift_xr(xml,z):
    for token in ('android.hardware.vr.headtracking','com.oculus.feature.PASSTHROUGH',
                  'org.khronos.openxr.permission.OPENXR_SYSTEM"','org.khronos.openxr.permission.OPENXR"',
                  'org.khronos.openxr.runtime_broker;org.khronos.openxr.system_runtime_broker'):
        assert token in xml,token
    feature,=[s for s in xml.split('E: uses-feature ')[1:] if 'oculus.software.vr.app.hybrid' in s.split('E: ',1)[0]]
    assert 'android:version(0x01010519)=(type 0x10)0x2' in feature.split('E: ',1)[0]
    items=re.split(r'(?m)^      E: ',xml)[1:]
    vr='android:name(0x01010003)="com.oculus.intent.category.VR"'
    launcher='android:name(0x01010003)="android.intent.category.LAUNCHER"'
    assert xml.count(vr)==1 and xml.count(launcher)==1
    activity,=[part for part in items if vr in part and '"dev.qph.swift.CalibrationActivity"' in part]
    assert '"dev.qph.swift.DkCalibrationActivity"' not in xml
    main,=[part for part in items if launcher in part]
    assert 'com.pvr.swift.MainActivity"' in main and vr not in main and main.startswith('activity ')
    assert activity.startswith('activity ') and launcher not in activity
    for token in ('"dev.qph.swift.CalibrationActivity"','"com.pvr.swift.CALIBRATE"',
                  'android:process(0x01010011)=":service"','android:launchMode(0x0101001d)=(type 0x10)0x3',
                  'android:excludeFromRecents(0x01010017)=(type 0x12)0xffffffff',
                  'android:exported(0x01010010)=(type 0x12)0x0',
                  'android:hardwareAccelerated(0x010102d3)=(type 0x12)0x0'):
        assert token in activity,token
    recv,=[s for s in items if s.startswith('receiver ') and '"com.pvr.swift.receiver.SwiftReceiver"' in s]
    assert 'android:process(0x01010011)=":service"' in recv and 'android:exported(0x01010010)=(type 0x12)0x0' in recv
    assert all('"pvr.intent.action.swift.vst'+suffix+'"' in recv for suffix in ('','.tob'))
    prefix='lib/arm64-v8a/'
    assert len([s for s in z.namelist() if s.endswith('.so')])==25
    assert prefix+'libpico_openxr_loader.so' not in z.namelist()
    loader=z.read(prefix+'libopenxr_loader.so')
    with zipfile.ZipFile(Q/'xr') as aar:
        assert loader==aar.read('jni/arm64-v8a/libopenxr_loader.so')
    exported=inspect(loader)[0]
    cal=z.read(prefix+'libqph_calibration.so')
    window=z.read(prefix+'libqphposes.so')
    frame={b'xrWaitFrame',b'xrBeginFrame',b'xrEndFrame',b'xrCreateSwapchain',b'xrAcquireSwapchainImage',
           b'xrWaitSwapchainImage',b'xrReleaseSwapchainImage'}
    for lib in (cal,window):
        exports,imports=inspect(lib)
        assert not exports and imports<=exported
        assert {b'xrCreateSession',b'xrCreateInstance',b'xrLocateSpace',b'xrSyncActions',b'xrGetActionStatePose'}<=imports
    assert frame<=inspect(cal)[1] and frame.isdisjoint(inspect(window)[1])
    assert inspect(cal,b'Java_')[0]=={
        b'Java_dev_qph_swift_CalibrationActivity_runSession',
        b'Java_dev_qph_swift_DkWindowHead_runSession',
        b'Java_dev_qph_swift_DkWindowHead_locateHead',
        b'Java_dev_qph_swift_DkCalibrationActivity_runSession',
        b'Java_dev_qph_swift_DkCalibrationActivity_locateHead'}
    assert b'xrCreatePassthroughFB' in cal
    assert b'Java_dev_qph_swift_PreviewSession_sample' in window and b'xrCreatePassthroughFB' not in window
    assert b'Java_dev_qph_swift_PreviewSession_peekFloor' in window
    assert b'XR_MND_headless' in window and b'xrConvertTimespecTimeToTimeKHR' in window
    assert b'PT_GetBodyTrackingData' not in window and b'libtracking.so' in window
    for event in (b'head_floor',b'grips',b'floor_read',b'head_read',b'grips_read'):
        assert event+b'\0' in window
    print('PASS: calibration-only hybrid VR manifest, standard loader, no preview frames or body overrides')

def unit(tmp):
    run(sys.executable,'-B','-m','unittest','discover','-s','tests','-p','test_*.py')
    prompt=tmp/'connect_prompt'
    prompt_classes=prompt/'classes'
    prompt_mocks=prompt/'mocks'
    prompt_classes.mkdir(parents=True)
    prompt_mocks.mkdir()
    run('javac','--release','8','-encoding','UTF-8','-cp',android,'-d',prompt_classes,
        'connect/PromptWindow.java')
    run('javac','--release','8','-encoding','UTF-8','-cp',prompt_classes,'-d',prompt_mocks,
        *sorted(Path('tests/connect_prompt').rglob('*.java')))
    run('java','-ea','-classpath',str(prompt_mocks)+os.pathsep+str(prompt_classes),
        'dev.qph.connect.PromptWindowTest')
    src=Path('swift/src/dev/qph/swift')
    classes=tmp/'classes'
    mocks=tmp/'dk_gatt'
    classes.mkdir()
    mocks.mkdir()
    run('javac','--release','8','-encoding','UTF-8','-cp',android,'-d',classes,*sorted(src.glob('*.java')),
        *sorted(Path('swift/compile-only').rglob('*.java')), 'tests/DkGattTest.java','tests/DkImuTest.java','tests/DkPipelineTest.java',
        'tests/DkCalibrationPipelineTest.java','tests/DkConnectionParametersTest.java',
        'connect/DkSession.java','connect/BodyState.java')
    classpath=os.pathsep.join((str(classes),str(android)))
    state=tmp/'body_state'
    state.mkdir()
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',state,
        'tests/dk_gatt/android/util/Log.java','tests/ConnectBodyStateTest.java')
    statepath=str(state)+os.pathsep+classpath
    run('java','-ea','-Djava.library.path='+str(state),'-classpath',statepath,
        'dev.qph.connect.ConnectBodyStateTest')
    # A loadable older library lacks the new JNI entry. Cover that separately.
    run(*shlex.split(host),'-x','c','-shared','-fPIC','-o',state/'libpico_openxr_loader.so','-',
        input=b'void qph_older_adapter(void) {}\n')
    run('java','-ea','-Djava.library.path='+str(state),'-classpath',statepath,
        'dev.qph.connect.ConnectBodyStateTest')
    run('java','-ea','-classpath',classpath,'dev.qph.swift.DkGattTest')
    run('java','-ea','-classpath',classpath,'dev.qph.swift.DkImuTest')
    run('java','-ea','-classpath',classpath,'dev.qph.swift.DkPipelineTest')
    run('java','-ea','-classpath',classpath,'dev.qph.swift.DkCalibrationPipelineTest')
    run('java','-ea','-classpath',classpath,'dev.qph.swift.DkConnectionParametersTest')
    ui=tmp/'dk_calibration_ui'
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',ui,
        'tests/dk_gatt/android/util/Log.java','tests/dk_gatt/android/os/SystemClock.java',
        *sorted(Path('tests/dk_calibration_ui').rglob('*.java')))
    manager=ui/'com/pvr/swift/util/CalibrateManager.class'
    original=manager.read_bytes()
    assert original.count(b'showCalibrateDialog$lambda_2')==1
    manager.write_bytes(original.replace(b'showCalibrateDialog$lambda_2',b'showCalibrateDialog$lambda-2'))
    run('java','-ea','-classpath',str(ui)+os.pathsep+classpath,'dev.qph.swift.DkCalibrationUiTest')
    activity=tmp/'dk_calibration_activity'
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',activity,
        'tests/dk_gatt/android/util/Log.java',*sorted(Path('tests/dk_calibration_activity').rglob('*.java')))
    run('java','-ea','-classpath',str(activity)+os.pathsep+classpath,'dev.qph.swift.DkCalibrationActivityTest')
    video=tmp/'calibration_video'
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',video,
        'tests/dk_gatt/android/util/Log.java',*sorted(Path('tests/calibration_video').rglob('*.java')))
    run('java','-ea','-classpath',str(video)+os.pathsep+classpath,'dev.qph.swift.CalibrationVideoTest')
    # Compile the simulated Bluetooth stack separately. Only the callback test shadows android.jar.
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',mocks,
        'tests/v2/android/os/IBinder.java','tests/v2/android/content/ComponentName.java',
        'tests/v2/android/content/BroadcastReceiver.java',
        *sorted(Path('tests/dk_gatt').rglob('*.java')))
    run('java','-ea','-classpath',str(mocks)+os.pathsep+classpath,'dev.qph.swift.DkGattCallbackTest')
    run('java','-ea','-classpath',str(mocks)+os.pathsep+classpath,'dev.qph.swift.DkReconnectTest')
    run('java','-ea','-classpath',str(mocks)+os.pathsep+classpath,'dev.qph.swift.DkPeripheralInputTest')
    sessions=tmp/'dk_session'
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',sessions,
        'tests/dk_gatt/android/util/Log.java','tests/dk_gatt/android/os/Looper.java',
        'tests/v2/android/os/IBinder.java','tests/v2/android/content/ComponentName.java',
        'tests/v2/android/content/Intent.java',*sorted(Path('tests/dk_session').rglob('*.java')))
    run('java','-ea','-classpath',str(sessions)+os.pathsep+classpath,'dev.qph.connect.DkSessionTest')
    v2=tmp/'v2'
    v2.mkdir()
    run('javac','--release','8','-encoding','UTF-8','-cp',classpath,'-d',v2,
        'tests/dk_gatt/android/util/Log.java','tests/dk_gatt/android/os/Looper.java',
        *sorted(Path('tests/v2').rglob('*.java')))
    testpath=str(v2)+os.pathsep+classpath
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftSettingsTest',tmp/'private')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftServiceTest')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftUiTest',tmp/'pages')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftPromptsTest')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftFitTest',tmp/'height')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftPowerTest',tmp/'power')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.SwiftXrTest',tmp/'xr')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.PreviewFloorTest')
    run('java','-ea','-classpath',testpath,'dev.qph.swift.CalibrationViewsTest')
    for test,files in [('DkRotation',[]),('DkHead',[]),('SwiftPreview',['preview']),('SwiftXR',['preview','preview_xr','calibration'])]:
        run(*shlex.split(host),'-I','native','-std=c11','-O2','-UNDEBUG','-Wall','-Wextra','-Werror',
            'tests/'+test+'.c',*['native/'+file+'.c' for file in files],'-lm','-pthread','-o',tmp/test)
        run(tmp/test,timeout=20)
    if '--swift-jni' in sys.argv:
        run(sys.executable,'-B','tests/UnityPreview.py',Q/'PvrSwift.apk',tmp/'SwiftPreview')
    run(sys.executable,'native/build.py','--test','--cc',host)
    if '--android-host' in sys.argv:
        run(sys.executable,'native/swift_probe.py','--test')
        run(sys.executable,'native/calibration_android_test.py')
    else:
        print('Skipped arm64 Android execution (use --android-host on an Android host)')

def inspect(lib,prefix=b'xr'):
    assert lib[:6]==b'\x7fELF\x02\x01' and struct.unpack_from('<H',lib,18)[0]==183
    shoff=struct.unpack_from('<Q',lib,40)[0]
    step,num=struct.unpack_from('<HH',lib,58)
    def section(i):return struct.unpack_from('<IIQQQQIIQQ',lib,shoff+i*step)
    exports=set();imports=set()
    for i in range(num):
        sec=section(i)
        if sec[1]!=11:continue
        names=section(sec[6])
        for off in range(sec[4],sec[4]+sec[5],sec[9]):
            idx,info,vis,ndx=struct.unpack_from('<IBBH',lib,off)
            if not idx or (info>>4)==0 or vis&3==2:continue
            name=lib[names[4]+idx:lib.index(b'\0',names[4]+idx)]
            if name.startswith(prefix):
                if prefix==b'Java_':assert info&15==2,name
                (exports if ndx else imports).add(name)
    return exports,imports

def validate(apk,tag,pkg):
    run(*sign,'verify',apk)
    run('zipalign','-c','4',apk)
    badging=text('aapt','dump','badging',apk)
    assert "package: name='"+pkg+"'" in badging
    assert "versionCode='"+{'QPHConnect':'1000606018','QPHTracker':'200005063'}[tag]+"'" in badging
    xml=text('aapt','dump','xmltree',apk,'AndroidManifest.xml')
    assert 'android:sharedUserId' not in xml
    assert 'android.permission.READ_PRIVILEGED_PHONE_STATE' not in xml
    with zipfile.ZipFile(apk) as z,apk.open('rb') as f:
        assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))
        for item in z.infolist():
            name=item.filename
            if name.endswith('.so') or name=='resources.arsc':
                f.seek(item.header_offset+26)
                pos=item.header_offset+30+sum(struct.unpack('<HH',f.read(4)))
                assert item.compress_type==0 and pos%(16384 if name.endswith('.so') else 4)==0
            if name.endswith('.so'):inspect(z.read(name))
            if name.endswith('.dex'):
                b=z.read(name);assert b[:4]==b'dex\n' and len(b)==struct.unpack_from('<I',b,32)[0]
        if tag=='QPHConnect':
            assert "launchable-activity: name='com.picovr.picostreamassistant.ui.MainActivity'" in badging
            connect_windows(xml)
            for needed in ['oculus.software.handtracking','com.oculus.permission.HAND_TRACKING',
                           'com.oculus.handtracking.version','com.oculus.intent.category.VR','com.pvr.swift','android.permission.WAKE_LOCK',
                           'StreamingGameActivity','android:foregroundServiceType','org.khronos.openxr.permission.OPENXR']:
                assert needed in xml
            # GameActivity installs its surface using AppCompat before loading libstreaming_server.
            # Keep the original compatible application theme and do not override it on the VR entry.
            application=xml.split('E: application ',1)[1].split('E: ',1)[0]
            assert 'android:theme' in application and '0x7f11036b' in application.lower()
            game,=[block.split('E: ',1)[0] for block in xml.split('E: activity ')[1:]
                   if 'com.picoxr.streaming.deviceservice.StreamingGameActivity"' in block.split('E: ',1)[0]]
            assert 'android:theme' not in game
            assert 'classes2.dex' in z.namelist()
            assert b'com.pvr.swift' in z.read('classes2.dex')
            assert "uses-permission: name='com.pvr.swift.permission.DK_STREAM'" in badging
            assert b'Ldev/qph/connect/DkSession;' in z.read('classes2.dex')
            assert b'dev.qph.swift.DkVrService' in z.read('classes2.dex')
            assert 'android.permission.ACCESS_FINE_LOCATION' not in xml
            for name in [b'getScanResults',b'startScan']:
                assert name in z.read('classes2.dex')
            if '--android-host' in sys.argv:
                run(sys.executable,'native/connect_ziptest.py','--apk',apk,'--font',apk.with_name('PICOSansR.ttf'))
            if '--pose-io' in sys.argv:
                run(sys.executable,'tools/check_body_api.py','--apk',apk)
                run(sys.executable,'native/connect_body_verify.py','--apk',apk)
                run(sys.executable,'native/swift_input_verify.py')
            assert b'Ldev/qph/connect/QuestCompat;' in z.read('classes.dex')
            from connect.build import classpath
            cp=classpath()
            assets=connect_inputs.resources()
            with tempfile.TemporaryDirectory() as classes, connect_inputs.code_archive(assets) as stock:
                run('javac','-cp',cp,'-d',classes,'tests/ConnectProductTest.java')
                run('java','-ea','-cp',classes+os.pathsep+cp,'ConnectProductTest',apk,stock)
                run('javac','-cp',cp,'-d',classes,'tests/ConnectPromptDexTest.java')
                run('java','-ea','-cp',classes+os.pathsep+cp,'ConnectPromptDexTest',apk,stock)
            main=z.read('classes.dex')
            assert 'com.picovr.permission.POWER_SCENE_CHANGE' not in xml
            for token in (b'Landroid/os/IPowerAdvisor', b'poweradvisor', b'notePowerSceneState'):
                assert token not in main and token not in z.read('classes2.dex')
            assert all(token in main for token in (b'start_stream_desktop', b'end_stream_desktop',
                       b'startSteamVR', b'Lcom/picovr/picostreamassistant/ui/DesktopActivity;'))
            print('PASS: desktop and SteamVR retained, no PICO PowerAdvisor dependency')
            assert b'txBadRate' not in main and b'getWifiGeneration' not in main
            assert b'getWifiStandard' in main
            with zipfile.ZipFile(assets) as src:
                for n in src.namelist():
                    if n==connect_font.SERVER:
                        original=src.read(n)
                        panel=z.read(n)
                        assert panel==connect_font.redirect(original)
                        offset=original.index(connect_font.STOCK_PATH.encode())
                        assert panel[:offset]==original[:offset] and panel[offset+32:]==original[offset+32:]
                        assert panel[offset:offset+37]==connect_font.PANEL_PATH.encode()+b'\0'
                    elif n.startswith(('lib/','res/','assets/font/')) and not n.endswith('libpico_openxr_loader.so'):
                        assert src.read(n)==z.read(n)
                assert src.read('resources.arsc')==z.read('resources.arsc')
            def so(n):return inspect(z.read('lib/arm64-v8a/lib'+n+'.so'))
            needed=so('streaming_server')[1];exports=so('pico_openxr_loader')[0];real=so('openxr_loader')[0]
            assert len(needed)==44 and needed<=exports and exports<=real
            print('PASS: 44/44 OpenXR imports, stock resources and only one app-local panel font path change')
        if tag=='QPHTracker':
            assert "launchable-activity: name='com.pvr.swift.MainActivity'" in badging
            assert 'BLUETOOTH_SCAN' in xml and 'BLUETOOTH_CONNECT' in xml
            assert 'SYSTEM_ALERT_WINDOW' not in xml
            for permission in ('RECEIVE_BOOT_COMPLETED','FOREGROUND_SERVICE','FOREGROUND_SERVICE_CONNECTED_DEVICE'):
                assert f"uses-permission: name='android.permission.{permission}'" in badging.splitlines()
            private='android:exported(0x01010010)=(type 0x12)0x0'
            keep,=[item.split('E: ',1)[0] for item in xml.split('E: service ')[1:]
                   if '"dev.qph.swift.DkReconnectService"' in item.split('E: ',1)[0]]
            assert private in keep and 'android:process' not in keep
            assert re.search(r'android:foregroundServiceType\(0x[0-9a-f]+\)=\(type 0x11\)0x10\b',keep),keep
            receiver,=[item for item in xml.split('E: receiver ')[1:]
                       if '"dev.qph.swift.DkReconnectService$ResumeReceiver"' in item.split('E: ',1)[0]]
            head=receiver.split('E: ',1)[0]
            assert private in head and 'android:process' not in head
            for event in ('BOOT_COMPLETED','MY_PACKAGE_REPLACED'):
                assert xml.count('"android.intent.action.'+event+'" (Raw:')==1
                assert 'android.intent.action.'+event+'"' in receiver.split('E: provider ',1)[0]
            assert 'com.pvr.swift.SwiftApplication' in xml and 'com.pvr.swift.SwiftAvatarActivity' in xml
            assert "versionName='2.0.5'" in badging
            swift_permissions(badging,xml)
            perm='com.pvr.swift.permission.DK_STREAM'
            declaration,=[item.split('E: ',1)[0] for item in xml.split('E: permission ')[1:]
                          if perm in item.split('E: ',1)[0]]
            assert 'android:protectionLevel(0x01010009)=(type 0x11)0x2' in declaration
            dk,=[item.split('E: ',1)[0] for item in xml.split('E: service ')[1:]
                 if '"dev.qph.swift.DkVrService"' in item.split('E: ',1)[0]]
            assert f'android:permission(0x01010006)="{perm}"' in dk
            assert 'android:exported(0x01010010)=(type 0x12)0xffffffff' in dk and 'android:process' not in dk
            swift_xr(xml,z)
            base=z.read('classes.dex')
            helper=z.read('classes2.dex')
            for c in ('SwiftApplication','MainActivity','MainV1Activity','SwiftActivity','SwiftAvatarActivity',
                      'fragment/ConnectFragment','sdk/JniWrapper','sdk/SwiftAdapter','data/SwiftRepo'):
                assert ('Lcom/pvr/swift/'+c+';').encode() in base
            for c in ('Platform','DkGatt','Peripheral','DkRecovery','DkStreamStats','DkVrService',
                      'DkReconnectService','DkReconnectService$ResumeReceiver','DkImu','DkImu$Sample','DkFactory','DkCadence','DkClock','DkDispatch','DkClockStats',
                      'DkIdentify','DkIdentify$Pulse','DkCaptureStats','DkSensorInput','DkRuntime','DkPipeline','DkCalibrationUi','DkWindowHead',
                      'SwiftSettings','SwiftServiceCompat','SwiftPrompts','SwiftPower','SwiftFitProvider',
                      'CalibrationActivity','CalibrationViews','CalibrationRequest','PreviewSession'):
                assert ('Ldev/qph/swift/'+c+';').encode() in helper
            for token in (b'com.pvr.swift.upper.limit',b'sys_tracking_tracker_wear_mode',
                          b'sys_tracking_tracker_waist_position',b'sys_tracking_enable_standalone_mode_tracker'):
                assert token in base and token in helper
            for token in (b'getConfig',b'setConfig',b'bindLocal',b'unbindLocal',b'finishDkCalibration',
                          b'isAppVisible',b'startSwiftService',b'showSwiftPrompt',b'puiVersion',b'internalVersion',
                          b'supportsUi',b'homeVersion',b'switchUi',b'chooseRetail',b'chooseDeveloper',
                          b'offerStorageRequest',b'uiCalibration',b'fitnessHeight',b'heightChoice',b'confirmHeight',
                          b'hasHeightUi',b'powerMode',b'observePower',b'releasePower',b'openCalibration',
                          b'previewResumed',b'previewPaused',b'adjustFloor'):
                assert token in base and token in helper
            for token in (b'pvr.intent.action.vrdisplay',b'com.pvr.vrdisplay',b'SwiftSettingsTest',
                          b'SwiftServiceTest',b'SwiftUiTest',b'SwiftPromptsTest',b'SwiftUiDexTest',
                          b'SwiftFitTest',b'SwiftPowerTest',b'privateAvatarFiles',b'SwiftXrTest',
                          b'com.pvr.seethrough.setting/.MainActivity',b'GUARDIAN_ADJUST_SETUP'):
                assert token not in base and token not in helper
            from connect.build import classpath
            cp=classpath()
            with tempfile.TemporaryDirectory() as classes:
                run('javac','-cp',cp,'-d',classes,'tests/SwiftDkCalibrationTest.java')
                run('java','-ea','-cp',classes+os.pathsep+cp,'SwiftDkCalibrationTest',Q/'PvrSwift.apk',apk)
            swift_ui(apk,helper)
            assert 'android:process(0x01010011)=":service"' in xml and '":avatar"' in xml
            assert all(field in helper for field in (b'arrivalHz=', b'maxGapMs=', b'processLosses='))
            assert b'Ldev/qph/swift/Platform;' in base and b'Ldev/qph/tracker/' not in base+helper
            assert all(test not in helper for test in (b'DkGattCallbackTest',b'DkGattTest',b'DkReconnectTest',
                                                       b'DkImuTest',b'DkImuVectors',b'DkClockVectors',b'DkSensorVectors',
                                                       b'DkPipelineTest',b'DkCalibrationPipelineTest',b'DkCalibrationUiTest'))
            with zipfile.ZipFile(Q/'PvrSwift.apk') as src:
                original=[n for n in src.namelist() if n.startswith(('lib/','res/','assets/','resources.arsc'))
                          and not n.startswith('assets/dexopt/') and not n.endswith('/')]
                for n in original:
                    raw=src.read(n)
                    if n=='lib/arm64-v8a/libil2cpp.so':
                        # Independently require that the entire diff is one module string.
                        assert raw.count(b'libtracking\0')==1
                        assert z.read(n)==raw.replace(b'libtracking\0',b'libqphposes\0'),n
                    else:assert raw==z.read(n),n
                assert sum(n.endswith('.so') for n in original)==14
                print('PASS: Swift files checked, only Unity module name changed in',len(original),'files')
            records=Path('tools/pose.sha256').read_text().splitlines()
            assert len(records)==16 and sum(n.endswith('.bytenn') for n in records)==9
            for line in records:
                h,n=line.split()
                file=('lib/arm64-v8a/' if n.endswith('.so') else 'assets/')+n
                assert sha(z.read(file))==h,file
            assert b'Java_dev_qph_swift_Platform_engineVersion' in z.read('lib/arm64-v8a/libqph_swift_probe.so')
            print('PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models')
            assert b'dev.qph.'+b'swiftapp' not in base+helper
            for suffix in ['MainActivity','MainV1Activity','SwiftActivity','TrackingModeActivity','service.SwiftService',
                           'privacy.PrivacyActivity','SwiftAvatarActivity','cover.CoverActivity']:
                assert ('com.pvr.swift/.'+suffix).encode() in base
            for suffix in ['WsChannelMultiProcessSharedProvider','androidx-startup','bdinstall.provider',
                           'DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION']:
                assert 'com.pvr.swift.'+suffix in xml
            if '--android-host' in sys.argv:run(sys.executable,'native/swift_ziptest.py','--apk',apk)
            if '--swift-jni' in sys.argv:
                run(sys.executable,'native/swift_verify.py',Q/'PvrSwift.apk','--repacked',apk)

def install(folder):
    for file in (folder/'customize.sh',folder/'action.sh',folder/'META-INF/com/google/android/update-binary'):
        run('sh','-n',file)
    action = 'am() { printf "%s\\n" "$@"; }; . "$1"'
    assert text('sh','-c',action,'sh',folder/'action.sh').splitlines()==[
        'start','--user','current','-n','com.pvr.swift/.MainActivity']
    env=dict(os.environ,MODPATH=str(folder),BOOTMODE='true',DEVICE='eureka',SDK='34',ABI='arm64-v8a',CONFLICT='')
    script="""
        abort() { echo "$*" >&2; exit 10; }
        getprop() { case "$1" in
          ro.product.device) echo "$DEVICE";;
          ro.build.version.sdk) echo "$SDK";;
          ro.product.cpu.abi) echo "$ABI";;
          sys.boot_completed) echo 1;; esac; }
        pm() {
            [ "$1" = path ] || exit 13
            if [ "$2" = "$CONFLICT" ]; then echo "package:/data/app/example.apk"
            elif [ -n "$TEST_APPS" ]; then
                echo "package:/data/app/mock/$2/base.apk"
                if [ "$TEST_APPS" = split ]; then echo "package:/data/app/mock/$2/split.apk"; fi
            fi
        }
        sha256sum() {
            case "$1" in
                /data/app/mock/com.pvr.swift/base.apk) echo "$TRACK_DIGEST  $1" ;;
                /data/app/mock/com.picovr.picostreamassistant/base.apk) echo "$CONNECT_DIGEST  $1" ;;
                *) command sha256sum "$@" ;;
            esac
        }
        set_perm_recursive() { [ "$1" = "$MODPATH/system" ] || exit 11; }
        set_perm() { [ "$*" = "$MODPATH/system/app/QPHTracker/dk/qph-dk-input 0 0 0755" ] || exit 12; }
        ui_print() { echo "$@"; }
        . "$MODPATH/customize.sh"
    """
    for change in [{},{'DEVICE':'other'},{'BOOTMODE':'false'},{'SDK':'33'},{'ABI':'x86_64'},
                   {'CONFLICT':'com.pvr.swift'},{'CONFLICT':'com.picovr.picostreamassistant'}]:
        proc=subprocess.run(['sh','-c',script],env={**env,**change},capture_output=True)
        assert proc.returncode==(10 if change else 0),(change,proc)
    # The ordinary source has no old-key exception. Only the exact 0.2.15 to 0.2.32
    # pair, signed with the same developer certificate, may be superseded.
    permit='allow_qph_updates=true' in (folder/'customize.sh').read_text().splitlines()
    current={}
    for tag,var in [('QPHTracker','TRACK_DIGEST'),('QPHConnect','CONNECT_DIGEST')]:
        apk=folder/'system/app'/tag/(tag+'.apk')
        current[var]=sha(apk.read_bytes())
        cert=text(*sign,'verify','--print-certs',apk)
        known='Signer #1 certificate SHA-256 digest: c7453b5cbed6504bcefe8da5c2a95d1adb08cc07e3a97b218dfe2d5ab72dfdce'
        assert permit==(known in cert.splitlines())
    old={'TRACK_DIGEST':'c6b707f001fdb770c6f7a93aadabf3afe9b68052a1b06b1b0e2bb75b0a2b84e7',
         'CONNECT_DIGEST':'89662f253a0a3c8adf743520fad1c7e1d4cf201841a939a7ac26890e517a8051'}
    prior={'TRACK_DIGEST':'84a5275feabbd19cb1fadb2e95c8bfd715143298d00a2ca8639ea4d8a9796bcd',
           'CONNECT_DIGEST':'cc2a82a2310efbdc04f99573f7a50e41488efc5c2b50263821ad4c7f7066fa00'}
    last={'TRACK_DIGEST':'b7a49dbfa6b3b5161d601da2c1461ab9766fbc0f111ad8c06f52bcc628e424b8',
          'CONNECT_DIGEST':'41d71f2e8f0f3f74d3eb948ce8bbff8fe1f0b0189087f08dc223e1a9ac0271e4'}
    previous={'TRACK_DIGEST':'55189e3991dd45390726d540581e2819b9b1e085cfb0f74e91f1d278f627a693',
              'CONNECT_DIGEST':'441c8dd58165f3428f7815badc12ccf57c4c6ffe3efde57c934c5c93267496e0'}
    installed19={'TRACK_DIGEST': '4d9d9b62c8e7e710d78a9f60968a256367d738af8622f4f3391ebaa07ca7f292', 'CONNECT_DIGEST': 'e875bd2d3f5e0fe33e944a58a779c4cf9da839af8229be48aa09c5935b99dd7a'}
    installed20={'TRACK_DIGEST':'d83030665331c567f352120ed8740b275108a6d2559cb024364a090c96d3a729','CONNECT_DIGEST':'a3f463deac9993ee0f6efd667cb07b8bb3fda653abf705c1695c0436aff50475'}
    installed21={'TRACK_DIGEST':'c63fb3ea41a26dce38801fe49e441955462879fbc5a56b7e630d48d2cbb55c39','CONNECT_DIGEST':'b81b35b3d190e8f49921f747c4093408390913348b36b744481424e376ce392b'}
    installed22={'TRACK_DIGEST':'349d8c592a619903a1335840941d5143f6f0d8743db93878a4adb0ad1a9d92f7','CONNECT_DIGEST':'ac50be8d66ed88a1040f9de1629b403c7741bd56227da4f03ab41c2f4ef72064'}
    installed23={'TRACK_DIGEST':'d64be0fccfcefe18e6d484d8c4c69aede743579f24d25ee0460dfdaace4270b0','CONNECT_DIGEST':'2cf0922730231b90bc8b0305c35b37aa2a38eea4378ad9354ab4f41a2ada64e6'}
    installed24={'TRACK_DIGEST':'36cb39ce8d03c6e64a09569d47af32cebc6286c615b83c24c009416b3fba60a7','CONNECT_DIGEST':'69bf7d0f2ce775251c8a03fe9e6fc5ecdb277d777bbc5f46c5e1edfdb6690ed6'}
    installed25={'TRACK_DIGEST':'3a8da6c80b17cc5bd30b24709c8d46f9d17f4c7714924757772ebdfeab084aa3','CONNECT_DIGEST':'89c5cbc3a53abedf2d777f21af80b9c86f678b64ddb27aae2793e0fd957454d1'}
    installed26={'TRACK_DIGEST':'da288686afd750c0cbc515be0ba66af76a60877197746f0314ad8e07986d1107','CONNECT_DIGEST':'b285c1ccc86f8b7900cc059b76f08284d6a14679f641cb7b2204c734d1714443'}
    installed27={'TRACK_DIGEST':'9fcada97945885a37407fc21306bc933849f97d1dae067b6215245ccbab2b4b5','CONNECT_DIGEST':'0a62b989707a8fdb3b697f17ff0896a3ac3aaef2937f731568cbc95c26d17cd8'}
    installed28={'TRACK_DIGEST': '093000a9ca8aa2a6b73892f1a1395b270fd5d471f567839d943947b978c6b54e', 'CONNECT_DIGEST': '6cca4f76892a782301bb79fd9f641d921154ab60e50471f33395b1ab8a174e02'}
    installed29={'TRACK_DIGEST': 'a5adc8d04413a409d8fc191e62888130634ce83a8f567e2393a5a3fb30ee7dec', 'CONNECT_DIGEST': '41a892a7aff35548bc4a590fbf7eaa3a24feb4d47cb29f771fe69d954a745b97'}
    installed30={'TRACK_DIGEST': '5c13279e3786da78135817d74891464149dc05cc7e80b750a0e432dd88a74e41', 'CONNECT_DIGEST': 'eb54fb321ac5ad029bec815a9e7ae46e17a2838d08ac4f561f4c2fab73a58e1a'}
    installed31={'TRACK_DIGEST': 'eddb7188d365d5cdd5c61e28cda5e11ea39ebee6b502ae82dd7af41c50eb98b8', 'CONNECT_DIGEST': 'eff55b462d65c208dae7a1617056962a86f02ae840dc4f863061557c8a110fe8'}
    installed32={'TRACK_DIGEST': 'abdfbc4d59516e542a3a9b90643846ccd4b9c19d02cc7c583d5ec2f4a6244483', 'CONNECT_DIGEST': '100361b0eea2383f9e6780ede9be492a948af07a54aa962959f3d1f9bf8b828d'}
    for pair,expected in [(installed32,0 if permit else 10),(installed31,0 if permit else 10),(installed30,0 if permit else 10),(installed29,0 if permit else 10),(installed28,0 if permit else 10),(installed27,0 if permit else 10),(installed26,0 if permit else 10),(installed25,0 if permit else 10),(installed24,0 if permit else 10),(installed23,0 if permit else 10),(installed22,0 if permit else 10),(installed21,0 if permit else 10),(installed20,0 if permit else 10),(installed19,0 if permit else 10),(current,0),(last,0 if permit else 10),(previous,0 if permit else 10),
                         ({**installed32,'TRACK_DIGEST':installed32['CONNECT_DIGEST']},10),
                         ({**installed31,'TRACK_DIGEST':installed31['CONNECT_DIGEST']},10),
                         ({**installed30,'TRACK_DIGEST':installed30['CONNECT_DIGEST']},10),
                         ({**installed32,'CONNECT_DIGEST':installed32['TRACK_DIGEST']},10),
                         ({**installed31,'CONNECT_DIGEST':installed31['TRACK_DIGEST']},10),
                         ({**installed30,'CONNECT_DIGEST':installed30['TRACK_DIGEST']},10),
                         ({**installed29,'TRACK_DIGEST':installed29['CONNECT_DIGEST']},10),
                         ({**installed29,'CONNECT_DIGEST':installed29['TRACK_DIGEST']},10),
                         ({**installed28,'TRACK_DIGEST':installed28['CONNECT_DIGEST']},10),
                         ({**installed28,'CONNECT_DIGEST':installed28['TRACK_DIGEST']},10),
                         ({**installed27,'TRACK_DIGEST':installed27['CONNECT_DIGEST']},10),
                         ({**installed27,'CONNECT_DIGEST':installed27['TRACK_DIGEST']},10),
                         ({**installed26,'TRACK_DIGEST':installed26['CONNECT_DIGEST']},10),
                         ({**installed26,'CONNECT_DIGEST':installed26['TRACK_DIGEST']},10),
                         ({**installed25,'TRACK_DIGEST':installed25['CONNECT_DIGEST']},10),
                         ({**installed25,'CONNECT_DIGEST':installed25['TRACK_DIGEST']},10),
                         ({**installed24,'TRACK_DIGEST':installed24['CONNECT_DIGEST']},10),
                         ({**installed24,'CONNECT_DIGEST':installed24['TRACK_DIGEST']},10),
                         ({**installed23,'TRACK_DIGEST':installed23['CONNECT_DIGEST']},10),
                         ({**installed23,'CONNECT_DIGEST':installed23['TRACK_DIGEST']},10),
                         ({**previous,'TRACK_DIGEST':previous['CONNECT_DIGEST']},10),
                         ({**last,'TRACK_DIGEST':last['CONNECT_DIGEST']},10),
                         ({**last,'CONNECT_DIGEST':last['TRACK_DIGEST']},10),
                         (old,0 if permit else 10),(prior,0 if permit else 10),
                         ({**prior,'CONNECT_DIGEST':prior['TRACK_DIGEST']},10),
                         ({**current,'TRACK_DIGEST':'0'*64},10),({**current,'CONNECT_DIGEST':'1'*64},10),
                         ({**current,'TRACK_DIGEST':old['CONNECT_DIGEST']},10),({**current,'TEST_APPS':'split'},10)]:
        proc=subprocess.run(['sh','-c',script],env={**env,'TEST_APPS':'yes',**pair},capture_output=True)
        assert proc.returncode==expected,proc
    print('PASS: Android test installs, signer gate, wrong hashes, crossed packages and split rejection')
    worker=folder/dk_engine.KIT/dk_engine.WORKER
    good_worker=worker.read_bytes()
    worker.write_bytes(b'corrupt')
    assert subprocess.run(['sh','-c',script],env=env,capture_output=True).returncode==10
    worker.write_bytes(good_worker)
    runtime=folder/dk_engine.RUNTIME/dk_engine.INPUT
    good_runtime=runtime.read_bytes()
    runtime.write_bytes(b'corrupt')
    assert subprocess.run(['sh','-c',script],env=env,capture_output=True).returncode==10
    runtime.write_bytes(good_runtime)
    font=folder/connect_font.FONT_ENTRY
    good_font=font.read_bytes()
    font.unlink()
    assert subprocess.run(['sh','-c',script],env=env,capture_output=True).returncode==10
    font.write_bytes(b'corrupt')
    assert subprocess.run(['sh','-c',script],env=env,capture_output=True).returncode==10
    font.write_bytes(good_font)
    next(folder.rglob('*.apk')).write_bytes(b'corrupt')
    assert subprocess.run(['sh','-c',script],env=env,capture_output=True).returncode==10
    print('PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity')

def package(tmp):
    archive=Path('dist/QPH-Quest3-0.2.33-experimental.zip')
    with zipfile.ZipFile(archive) as z:
        assert not z.testzip()
        assert z.read('module.prop') == Path('module/module.prop').read_bytes()
        version, = [line.split('=',1)[1] for line in z.read('module.prop').decode().splitlines()
                    if line.startswith('version=')]
        assert archive.stem == 'QPH-Quest3-' + version
        names={'QPHConnect':'com.picovr.picostreamassistant','QPHTracker':'com.pvr.swift'}
        payload={f'system/app/{tag}/{tag}.apk' for tag in names}|{connect_font.FONT_ENTRY}
        runtime={dk_engine.RUNTIME+name:z.read(dk_engine.RUNTIME+name)
                 for name in [*dk_engine.assets(),dk_engine.INPUT]}
        payload |= runtime.keys()
        assert {n for n in z.namelist() if n.startswith('system/')}==payload
        for name,expected in dk_engine.assets().items():
            assert sha(runtime[dk_engine.RUNTIME+name]) == expected
        binary=dk_engine.RUNTIME+dk_engine.INPUT
        assert z.read(binary).startswith(b'\x7fELF\x02\x01')
        assert (z.getinfo(binary).external_attr >> 16) & 0o777 == 0o755
        for name in runtime.keys()-{binary}:
            assert not (z.getinfo(name).external_attr >> 16) & 0o111
        with zipfile.ZipFile(io.BytesIO(z.read('system/app/QPHTracker/QPHTracker.apk'))) as apk:
            assert apk.read('assets/qph/dk-runtime.sha256')==dk_engine.runtime_manifest(runtime)
        worker=dk_engine.KIT+dk_engine.WORKER
        assert z.read(worker).startswith(b'\x7fELF\x02\x01')
        assert not (z.getinfo(worker).external_attr >> 16) & 0o111
        assert b'dk-test/' not in z.read('action.sh') and b'dk-engine-test' not in z.read('customize.sh')
        assert not any('libpvrtrackingservice.so' in item for item in z.namelist())
        payload.add(worker)
        assert z.read('checksums.txt').decode()==''.join(sha(z.read(n))+'  '+n+'\n' for n in sorted(payload))
        assert sha(z.read(connect_font.FONT_ENTRY))==connect_font.FONT_SHA
        assert len(z.namelist())==len(set(z.namelist()))
        assert set(z.namelist())-payload=={
            'module.prop','customize.sh','action.sh','checksums.txt','LICENSE-OpenXR.txt','LICENSE-Khronos.txt',
            'META-INF/com/google/android/update-binary','META-INF/com/google/android/updater-script'}
        if '--android-host' in sys.argv:
            run(sys.executable,'-B','native/dk_engine_verify.py','--module',archive,'--sensors','--inference','--stream')
        folder=tmp/'module';z.extractall(folder)
        for tag,pkg in names.items():validate(folder/'system/app'/tag/(tag+'.apk'),tag,pkg)
        install(folder)
    if '--android-host' in sys.argv:
        # The install rejection tests deliberately damage the scratch copies.
        # Run the launcher-to-server exercise against a fresh, verified extract.
        run(sys.executable, '-B', 'tests/dk_full.py', '--module', archive)
    print('PASS: '+sha(archive.read_bytes())+'  '+str(archive))
if __name__=='__main__':
    with tempfile.TemporaryDirectory() as tmp:
        if '--package-only' not in sys.argv:unit(Path(tmp))
        package(Path(tmp))
