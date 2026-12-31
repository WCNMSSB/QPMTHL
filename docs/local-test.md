# 本地构建和测试记录

下列输出来自构建主机，路径已简化。

## 0.2.2 本地结果

解释见[验证记录](verification.md)。

```text
Connect 7717 classes, one original SteamVR request site, {confirmSwift=1, deviceProperty=4, getScanResults=6, installationId=1, noPicoSerial=2, openSwift=1, registerLocal=10, startGame=1, startScan=3, steamRequestResult=1}
$QTOOLS/libpico_openxr_loader.so
$QTOOLS/libqph_swift_probe.so
Verified 3 Application cache writes for the privacy, cover and SDK paths
Swift 5670 original classes, platform calls: {app=3, bleAvailable=1, bluetoothEnabled=6, identifier=9, init=1, localBinding=2, needsPicoRadioReload=1, noHardwareSerial=2, profile=4, register=19, requestBluetooth=1, send=23, service=2, supports=1, transport=1, unityLibraries=1}
Updated 9 component references and 6 package names
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): false
Verified using v3 scheme (APK Signature Scheme v3): true
Verified using v4 scheme (APK Signature Scheme v4): false
Verified for SourceStamp: false
Number of signers: 1
package: name='com.picovr.picostreamassistant' versionCode='1000606000' versionName='10.6.6' platformBuildVersionName='14' platformBuildVersionCode='34' compileSdkVersion='34' compileSdkVersionCodename='14'
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): false
Verified using v3 scheme (APK Signature Scheme v3): true
Verified using v4 scheme (APK Signature Scheme v4): false
Verified for SourceStamp: false
Number of signers: 1
package: name='dev.qph.swiftapp' versionCode='200005045' versionName='2.0.5' platformBuildVersionName='14' platformBuildVersionCode='34' compileSdkVersion='34' compileSdkVersionCodename='14'
9cf4711f4f68d29caed539432d59a426c7a234bc771f8374595bc4ea66008834 dist/QPH-Quest3-0.2.2-experimental.zip

PASS DkGatt synthetic command, response and rejection cases
loader opened, xrGetInstanceProcAddr=found
xrInitializeLoaderKHR=-51
xrGetBodyTrackerPosePICO unavailable (-7)
missing xrDestroyInstance
omitting unavailable optional extension XR_PICO_body_tracking
omitting unavailable optional extension XR_BD_motion_tracking
omitting unavailable optional extension XR_EXT_eye_gaze_interaction
xrCreateInstance=-9, extensions=4/7
/interaction_profiles/bytedance/pico4_controller -> Touch, submitted=6/10, result=0
/interaction_profiles/bytedance/pico4s_controller -> Touch, submitted=6/10, result=0
/interaction_profiles/bytedance/pico_neo3_controller -> Touch, submitted=6/10, result=0
/interaction_profiles/bytedance/pico4s_controller -> Touch, submitted=0/4, result=-22
xrEndFrame accepted first stereo projection (video content unverified)
OpenXR host adapter tests passed
linker: Warning: failed to find generated linker configuration from "/linkerconfig/ld.config.txt"
WARNING: linker: Warning: failed to find generated linker configuration from "/linkerconfig/ld.config.txt"
Missing engine returned null
linker: Warning: failed to find generated linker configuration from "/linkerconfig/ld.config.txt"
WARNING: linker: Warning: failed to find generated linker configuration from "/linkerconfig/ld.config.txt"
pico_sensor::getVersion() = 1.0.0.54
$QTOOLS/libqph_swift_probe.so
libopenxr_loader.so loaded directly from Connect APK, 3 entry points resolved
libpico_openxr_loader.so loaded directly from Connect APK, 3 entry points resolved
libpico_connect_hmd.so loaded directly from Connect APK, 2 entry points resolved
libstreaming_server.so loaded directly from Connect APK, 5 entry points resolved
PASS: 44/44 OpenXR imports and original resources/streaming libraries
PASS: Swift original resources, assets and libraries, 1528 files
PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models
Verified 22 uncompressed ARM64 libraries
libmain.so: 1 exports resolved from APK
libunity.so: 1 exports resolved from APK
libil2cpp.so: 2 exports resolved from APK
libQnnCpu.so: 1 exports resolved from APK
libQnnSystem.so: 1 exports resolved from APK
libqph_swift_probe.so: 1 exports resolved from APK
libswift.so: 34 exports resolved from APK
libtracking.so: 14 exports resolved from APK
libcontroller_service.so: 20 exports resolved from APK
libAlgSwiftBodyPose.so: 33 exports resolved from APK
libpico_controller_tracking.pxr.so: 52 exports resolved from APK
pico_sensor::getVersion() = 1.0.0.54
swift: JNI 1.6, 33 expected error returns
tracking: JNI 1.6, 10 expected error returns
controller_service: JNI 1.6, nativeCheckInit=false
24 original ARM64 and Unity files preserved
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: 9cf4711f4f68d29caed539432d59a426c7a234bc771f8374595bc4ea66008834  dist/QPH-Quest3-0.2.2-experimental.zip
```

## 0.2.3 本地完整回归

`python3 tests/run.py --android-host --swift-jni`，以下为关键输出。

```text
Ran 6 tests in 0.005s
OK
PASS DK synthetic setup, role promotion, mode switching, bond and retry cases
PASS synthetic Android 34 GATT callbacks, role promotion, mode changes, reconnect and failures
OpenXR host adapter tests passed
pico_sensor::getVersion() = 1.0.0.54
Verified 22 uncompressed ARM64 libraries
pico_sensor::getVersion() = 1.0.0.54
swift: JNI 1.6, 33 expected error returns
tracking: JNI 1.6, 10 expected error returns
controller_service: JNI 1.6, nativeCheckInit=false
24 original ARM64 and Unity files preserved
PASS: desktop and SteamVR retained, no PICO PowerAdvisor dependency
PASS: 44/44 OpenXR imports and original resources/streaming libraries
PASS: Swift original resources, assets and libraries, 1528 files
PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: 408898c7572fa59ef04514d3d463c8a9a6f11cd4f53c8b289b2915588d054c0e  dist/QPH-Quest3-0.2.3-experimental.zip
```

## 0.2.4 本地完整回归

`python3 tests/run.py --android-host --swift-jni --pose-io`，以下为关键输出。

```text
Verified desktop start/stop calls, native events, return codes and power reporter
Ran 6 tests in 0.005s
OK
PASS DK synthetic setup, role promotion, mode switching, bond and retry cases
[mock] QphDk session=1 windowMs=5000 packets=200 arrivalHz=40.0 maxGapMs=25 length=4-4
[mock] QphDk session=1 windowMs=5000 packets=0 arrivalHz=0.0 maxGapMs=5000 length=n/a
PASS synthetic Android 34 GATT callbacks, role promotion, mode changes, reconnect and failures
OpenXR host adapter tests passed
pico_sensor::getVersion() = 1.0.0.54
Matching declarations: 0/9
ARM64 reader: 24 records, stride 240 bytes, pose offsets [8, 72]
PASS Sparrow Station event to 12/18 double arguments and separate 64-bit timestamp
PASS head/IMU timestamps scaled by 1e-9, interpolation fraction, short input and equal-time branches
Verified 22 uncompressed ARM64 libraries
pico_sensor::getVersion() = 1.0.0.54
swift: JNI 1.6, 33 expected error returns
tracking: JNI 1.6, 10 expected error returns
controller_service: JNI 1.6, nativeCheckInit=false
24 original ARM64 and Unity files preserved
PASS: desktop and SteamVR retained, no PICO PowerAdvisor dependency
PASS: 44/44 OpenXR imports and original resources/streaming libraries
PASS: Swift original resources, assets and libraries, 1528 files
PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: 65f42d736f4592eef5ff3d7b51e3c0390a27dc654e79b862439abe4f352f1d99  dist/QPH-Quest3-0.2.4-experimental.zip
```

## 0.2.5 本地完整回归

`python3 tests/run.py --android-host --swift-jni --pose-io`，使用 Unicorn 2.1.4 和 pyelftools 0.32。以下为关键输出。

```text
Ran 7 tests in 0.017s
OK
PASS DK synthetic setup, role promotion, mode switching, bond and retry cases
PASS synthetic Android 34 GATT callbacks, role promotion, mode changes, reconnect and failures
PASS V2 settings: three processes, wear/waist, 2/5 limits, corruption and isolation
PASS V2 private service: original intent, unsupported radio, isolation and denial
OpenXR host adapter tests passed
pico_sensor::getVersion() = 1.0.0.54
PASS Sparrow Station event to 12/18 double arguments and separate 64-bit timestamp
PASS head/IMU timestamps scaled by 1e-9, interpolation fraction, short input and equal-time branches
Verified 22 uncompressed ARM64 libraries
pico_sensor::getVersion() = 1.0.0.54
swift: JNI 1.6, 33 expected error returns
tracking: JNI 1.6, 10 expected error returns
controller_service: JNI 1.6, nativeCheckInit=false
PASS: desktop and SteamVR retained, no PICO PowerAdvisor dependency
PASS: 44/44 OpenXR imports and original resources/streaming libraries
PASS: Swift original resources, assets and libraries, 1528 files
PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: ab9df5c009fff5f88e1e094bfc2201ca3d378b4bad465ef8c2f5cd6db19c6fc2  dist/QPH-Quest3-0.2.5-experimental.zip
```

## 0.2.6 本地完整回归

`python3 -B tests/run.py --android-host --swift-jni --pose-io`。以下为关键输出。另从源码包在独立目录重新提取原版 APK、官方库及模型，重新编译、签名并核对安装包，SHA-256 一致。测试主机的独立 ART 初始化未成功，所以这组结果没有包含 Android 页面实测。Android ARM64 linker 的常规配置提示与前版相同。

```text
Ran 18 tests in 0.025s
OK
PASS DK synthetic setup, role promotion, mode switching, bond and retry cases
PASS synthetic Android 34 GATT callbacks, role promotion, mode changes, reconnect and failures
PASS V2 settings: three processes, wear/waist, 2/5 limits, corruption and isolation
PASS V2 private service: original intent, unsupported radio, isolation and denial
PASS PICO 4 Ultra 5.15.4, V2 UI with no receiver, V1/V2 choice, cold starts and denial
PASS Swift OSUI prompt dispatch, message, icons, recycled bitmap, missing resources and denial
OpenXR host adapter tests passed
pico_sensor::getVersion() = 1.0.0.54
PASS Sparrow Station event to 12/18 double arguments and separate 64-bit timestamp
PASS head/IMU timestamps scaled by 1e-9, interpolation fraction, short input and equal-time branches
PASS signed Swift DEX: privacy, system update branches, native wear page, menus, real transport
pico_sensor::getVersion() = 1.0.0.54
PASS: desktop and SteamVR retained, no PICO PowerAdvisor dependency
PASS: 44/44 OpenXR imports and original resources/streaming libraries
PASS: PICO 4 Ultra firmware values, original cover, wear mode and OSUI resources
PASS: Swift original resources, assets and libraries, 1528 files
PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: ef41434cb856820367761e3de45c4f5c2a96d29593ed800eab978abda884f321  dist/QPH-Quest3-0.2.6-experimental.zip
```

## 0.2.7 本地完整回归

运行 `python3 -B tests/run.py --android-host --swift-jni --pose-io`。23 项 Python 用例覆盖设备只读解析和发布脱敏等。另运行 Java 隔离用例、签名 DEX 分支核对、ARM64 动态加载和 JNI 模拟、OpenXR 模拟以及安装脚本测试。手机上的独立 ART 初始化未成功，未执行 Android 页面、权限弹窗或系统 Binder 验证。

```text
Ran 23 tests in 0.022s
OK
PASS DK synthetic setup, role promotion, mode switching, bond and retry cases
PASS synthetic Android 34 GATT callbacks, role promotion, mode changes, reconnect and failures
PASS V2 settings: three processes, wear/waist, 2/5 limits, corruption and isolation
PASS V2 private service: original intent, unsupported radio, isolation and denial
PASS Swift storage request once per home window and calibration UI on missing client
PASS PICO 4 Ultra 5.15.4, V2 UI with no receiver, V1/V2 choice, cold starts and denial
PASS Swift OSUI prompt dispatch, message, icons, recycled bitmap, missing resources and denial
PASS V2 private Fit service: Stature only, 100-250 cm, UI defaults, IPC contract, restart and failure
PASS Swift power service: Android power saver, unknown and denied, observer lifecycle
OpenXR host adapter tests passed
pico_sensor::getVersion() = 1.0.0.54
PASS Sparrow Station event to 12/18 double arguments and separate 64-bit timestamp
PASS head/IMU timestamps scaled by 1e-9, interpolation fraction, short input and equal-time branches
PASS signed Swift DEX: privacy, system update branches, native wear page, menus, real transport
PASS signed Swift DEX: 10 storage checks, 3 request sites, grants, refusals, cancellations
PASS signed Swift DEX: 4 height entry points, confirmation, cancellation, power observer
PASS signed Swift DEX: restored guide, wear source, existing retail home and back stack
pico_sensor::getVersion() = 1.0.0.54
swift: JNI 1.6, 33 expected error returns
tracking: JNI 1.6, 10 expected error returns
controller_service: JNI 1.6, nativeCheckInit=false
PASS: desktop and SteamVR retained, no PICO PowerAdvisor dependency
PASS: 44/44 OpenXR imports and original resources/streaming libraries
PASS: stock storage declarations, target SDK 29 and private Stature provider
PASS: PICO 4 Ultra firmware values, original cover, wear video, height reel and OSUI resources
PASS: Swift original resources, assets and libraries, 1528 files
PASS: 7 SHA-verified original PICO stack libraries and 9 ByteNN models
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: 230481deb00d5853f9f309dd47b6bfe5aeefa8941f1a0682e050cd43a5a84d7e  dist/QPH-Quest3-0.2.7-experimental.zip
```


## 0.2.10 本地完整回归

0.2.9 与 0.2.10 的四个签名 APK 均由同一开发证书签署。追踪器逐字节相同，互联只有串流库一处固定长度字体路径变化。原厂 ICON 和主字体按摘要校验。第一轮独立加载成品库后，退出测试进程时因未创建 Android Binder 服务而触发原库全局析构断言。测试现分别销毁两个 ImGui 上下文，然后按现有动态测试方式结束隔离进程，保留失败退出码。未验证厂商 Binder 全局析构。

`python3 -B tests/run.py --android-host --swift-jni --pose-io` 在本地检查原生库加载、图集构建、模拟安装、签名 APK、OpenXR 及姿态输入输出。后续补充字体配套校验和新日志的脱敏单测。与[真机证据](verification.md#0210-互联进入-vr)分别记录。

```text
PASS: Connect panel constructor, missing font, PICO Sans, merged icons, CJK and atlas rebuild x2
PASS: 44/44 OpenXR imports, stock resources and only one app-local panel font path change
PASS: Magisk script syntax and mock install, target guards, conflict handling, integrity
PASS: 09feb17c9b9ffa0d06094d5a2023336746d3bdf4d11c566b16a5f73f572012f3  dist/QPH-Quest3-0.2.10-experimental.zip
```

## 0.2.11 本地完整回归

运行 `python3 -B tests/run.py --android-host --swift-jni --pose-io`，31 项 Python 测试、原生模拟与 ARM64 成品加载、签名 APK、模拟安装和姿态接口检查通过。对照 0.2.9 至 0.2.11 六个 APK，签名证书一致，追踪器字节相同。与 0.2.10 相比，互联的内容变化限于 classes.dex、classes2.dex 和 libpico_openxr_loader.so。主机断言不能判断佩戴感受、游戏画面和追踪效果。

## 0.2.12 本地完整回归

32 项 Python 测试和 `python3 -B tests/run.py --android-host --swift-jni --pose-io` 通过。主机和 ARM64 成品都覆盖聚焦前的首个有效视野、非对称垂直角、水平角保持、重置、无效参数与视频姿态合成。对照 0.2.11 校验四个 APK 签名，追踪器哈希不变，互联仅适配器内容变化。

## 0.2.13 本地完整回归

- 33 项 Python 测试、`python3 -B tests/run.py --android-host --swift-jni --pose-io` 和四份签名比对通过。[签名 DEX](../tests/ConnectProductTest.java) 验证串流产品名与显示名的调用链分开，ID 和系统版本路径保留。成品只变更互联内的两个 DEX 和 OpenXR 适配器。
- 主机和签名 APK 内的 ARM64 适配器都在模拟运行时验证了双眼、面板、格式回退、原本关闭转换、超时、上下文变化、销毁、提交和释放失败。
- 另在 Mesa llvmpipe 上运行 [实际 GLES 测试](../tests/ConnectColor.c)。输出 RGBA 27/128/221/170 至 sRGB 附件。启用自动写入编码时读回 92/188/239/170，只等待一个眼链时不变，两者均就绪后读回原值，第一次释放后又恢复 92/188/239/170。未在此模拟 Quest 面板或 PC 视频。

## 0.2.14 本地完整回归

34 项 Python 测试与 `python3 -B tests/run.py --android-host --swift-jni --pose-io` 通过。主机和签名互联 APK 内的 ARM64 适配器都验证了握把定位、指向方向、线速度和角速度、左右手分离、失败回退及重新建立会话。对照 0.2.13 的四份 APK 开发签名相同。追踪器 APK 与字体逐字节一致，互联内仅 `libpico_openxr_loader.so` 内容发生变化。
