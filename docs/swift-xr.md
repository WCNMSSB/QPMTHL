# PICO 体感追踪器的启动、显示和姿态库验证

检查对象是用户提供的 sparrow 5.15.4 固件里的 `PvrSwift.apk`，包名 `com.pvr.swift`，应用版本 2.0.5，版本号 200005045。以下原版分支和返回值只适用于该构建。原文件 SHA-256 为 `948181c9aff45b1c11cd23e39229588c6f48118c5acce279f6d3440d32dc78fa`。

**在本机 Android ARM64 环境，官方姿态库返回版本 `1.0.0.54`。** 此项测试独立于[真机联调](verification.md)。版本检测未向算法传入传感器数据，未初始化模型，也未验证实时跟踪。

## 原版应用如何选择界面

1. 启动入口 `MainActivity` 是 Android 的 `FragmentActivity`。它经 `SwiftRepo` 和 `SwiftAdapter` 调用 `SwiftImpl.isVersionSupported`。原版依赖 `smartisanos.config.ProductConfig` 中的 `FEAT_SWIFT` 和 `FEAT_SWIFT_VERSION2`，还会读取系统属性。两个版本均不支持时会显示 `SystemUpdateFragment`。Quest 上出现此页并不能说明需要更新 Quest 系统。
2. 通过版本检查后，`ControllerUpgradeManager` 才会检查 `NativeLib.GetControllerProtocolType()`。返回值为 1 时进入手柄升级提示。缺少站点客户端时返回 −2，原版逻辑仍会继续。
3. 在默认启动模式下，`getSwiftVersion() == 2` 进入 V2 页面，其他值会进入 V1 页面。缺少服务返回的 −1 也会进入 V1 分支。打开 V1 页面无法证明识别到开发者版追踪器。
4. `AvatarActivity` 和 `SwiftAvatarActivity` 在独立的 `:avatar` 进程中使用 Unity，`SwiftService` 则运行在 `com.pvr.swift.service`。跨进程的配对状态和动作数据需分别验证。

原版要求 OpenGL ES 3.0，`libunity.so` 导入 `eglInitialize`。Unity 资源包含 OculusXRPlugin 清单和 `RuntimeLoadOVRPlugin` 等初始化项，但 14 个 ARM64 库中没有 `libOculusXRPlugin.so`、`libOVRPlugin.so` 或 `libopenxr_loader.so`，也未见直接导入的 OpenXR 入口。资源中出现 Oculus 名称不足以证明应用能在 Quest 建立 XR 会话。这里保留原应用的窗口与 Unity 资源。互联串流使用独立的 [OpenXR 适配器](../native/README.md)。

## 缺少 PICO 客户端时的实际返回值

三套 JNI 库直接依赖 `liblog.so`、`libm.so`、`libdl.so` 和 `libc.so`。PICO 客户端由 `dlopen` 单独加载。下表来自官方 ARM64 指令的离线执行，假设 Java 类和字段可用，客户端的 `dlopen` 和 `dlsym` 均失败。三库的 `JNI_OnLoad` 仍返回 `0x10006`。这项验证没有覆盖 Java 应用启动时的系统权限、厂商服务、界面逻辑和 Android 动态链接命名空间。

| 应用库和缺少的客户端 | 调用 | 结果 |
| --- | --- | --- |
| `libswift.so` 缺少 `libtrackingclient.pxr.so` | `JniWrapper` 的 28 个整数接口，包括版本、配对、发现、校准、回调注册和固件升级 | 全部 −1 |
| 同上 | `getDevices`、`getTrackerDevices`、`getHeadTrackingData` | 全部 `null` |
| 同上 | `getFootPositionY`、`getGuessHeight` | 分别为 −10.0f、−1.0f |
| `libtracking.so` 缺少 `libstationclient.pxr.so` | `NativeLib.GetControllerProtocolType` | −2 |
| `libtracking.so` 缺少 `libtrackingclient.pxr.so` | `NativeLib.SetSwiftAlgorithmParam`、`NativeLib.GetGuessHeight` | 分别为 −1、−1.0d |
| 同上 | `PT_GetBodyTrackingData`、`PT_GetConnectTrackerCount`、`PT_GetHeadTrackingData`、`PT_GetControllerData`、`PT_GetHandStateWithMask`、`PT_GetHandStateWithParam`、`PT_GetSupportedTrackingMode` | 全部 −1 |
| `libcontroller_service.so` 缺少 `libpxrcontrollerclient.pxr.so` | `nativeForceInit` 后的 `nativeCheckInit` | `false` |

最后一行需要额外注意。静态检查显示，`nativeEnterPairing` 和 `nativeGetControllerProtocolType` 会直接调用 `createControllerClient`，初始化不成功时继续调用存在崩溃风险。原版 DEX 中未发现直接调用这两个接口的指令。应用的手柄升级检查走的是表中 `NativeLib` 的路径。

从同一固件提取的 `libtrackingclient.pxr.so` 导出 Swift 需要的配对、发现、校准和追踪接口，包括 `startSwiftTrackerPairing`、`startTrackerPairing` 和 `GetBodyTrackingData`。客户端又依赖 PICO 的共享内存和跟踪缓冲库、系统 Binder 服务等。仅加载客户端或算法文件无法建立追踪器无线连接。

## 复核方式

以下命令在项目根目录运行，`QTOOLS` 指向构建临时目录，内有原版 `PvrSwift.apk`。离线错误路径测试使用 Python 3、`unicorn==2.1.4` 和 `pyelftools==0.32`，无需连接设备。

```sh
python3 native/swift_verify.py "$QTOOLS/PvrSwift.apk"
python3 native/swift_verify.py "$QTOOLS/PvrSwift.apk" --repacked "$QTOOLS/QPHTracker.apk"
```

第一条运行原库构造函数、JNI 加载入口和缺库分支，Java VM 与系统调用由单线程测试环境提供。第二条检查重打包 APK 中的 14 个原生库和 10 个 Unity 文件。0.2.8 只允许下文记录的一处等长模块名变化。应用源码、清单、DEX 和签名不在这 24 项的比较范围内。

`native/swift_probe.cpp` 只调用官方 `libAlgSwiftBodyPose.so` 的 `pico_sensor::getVersion()`。应用通过 `dev.qph.swift.Platform.engineVersion()` 读取结果。首次调用在当前进程内缓存，失败时返回 `null` 并记录 `QPH-Swift` 日志。探针未推测姿态算法其他函数的 C++ 参数、内存布局或生命周期。

```sh
python3 native/swift_probe.py
python3 native/swift_probe.py --test
```

构建使用 Android ARM64 NDK，支持通过 `QPH_CC` 和 `QPH_NDK_INCLUDE` 指定编译器与头文件。输出为 `$QTOOLS/libqph_swift_probe.so`。本机动态测试需要可执行的 Android `/system/bin/linker64`，默认读取 `$QTOOLS/pose/`，也可用 `--pose` 指定其他提取目录。它校验原版 APK 中的 `libc++_shared.so` 以及固件中的 `libAlgSwiftBodyPose.so`、`libbytenn.so` 和 `libSNPE.so`，只在测试子进程中指定本机系统库路径。两个独立进程分别验证缺少引擎时返回空值和加载后连续两次读取版本。测试程序只实现接收字符串的 JNI 接口，没有启动 Android 虚拟机。

## 重打包后的动态测试

```sh
python3 native/swift_ziptest.py --apk "$QTOOLS/QPHTracker.apk"
```

使用同一构建环境和 `llvm-nm` 或 `aarch64-linux-gnu-nm`。测试先核对 25 个 ARM64 库的内容和存储方式，再直接使用 APK 的 `!/lib/arm64-v8a` 路径。14 个库共解析 180 个导出符号，`dladdr` 确认这些符号来自包内。除版本探针外，测试只解析入口地址，不调用算法接口。

| 入口来源 | 已解析数量 |
| --- | ---: |
| 控制器跟踪库的 `alg_*`、`Algorithm*`、`getAlgorithm*` | 52 |
| 姿态库 `pico_sensor` 的指定 C++ 导出 | 33 |
| 原版 `libswift.so`、`libtracking.so`、`libcontroller_service.so` | 68 |
| Unity、IL2CPP、QNN 和版本探针 | 7 |
| 追踪器的标准加载器、校准和窗口适配器 | 20 |

本机测试发现，仅加载 `libpico_controller_tracking.pxr.so` 就会启动 `SwiftEventReport` 工作线程。初次测试在退出阶段等待超过 10 秒。符号检查改为独立子进程，检查后通过 `_Exit` 结束，未验证厂商库的正常卸载过程。应用的版本探针只加载姿态库，不主动加载该控制器库。

真机验收还需分别检查开发者版和正式版的配对、断开后重连、校准、关节随真实动作变化、Unity 预览与游戏内姿态一致性。配对结果和实际动作必须能够独立复现。

## 0.2.6 的版本读取、引导和提示

PICO 4 Ultra 的 `sparrow b8046` OTA 中，system 分区的 `/system/build.prop` 同时给出 `ro.pui.build.version=5.15.4` 和 `ro.build.display.id=5.15.4`。vendor 分区的 `/build.prop` 给出 `ro.pvr.internal.version=c000_rf01_bv1.0.1_sv5.15.4_202601232111_sparrow_b8046_user`。应用内仅将 `RomUtils.getPUIVersion`、`CommonUtils.getPUIVersion` 与 `CommonUtils.getInternalVersion` 接到这组返回值，不写系统属性、Build、设备型号或互联。

| 原应用位置 | 应用内处理 |
| --- | --- |
| MainActivity、CoverFragment 和设置 | 9 个 UI 能力检查调用 `supportsUi`，5 个主页版本读取调用 `homeVersion`。正式版页面可用，默认选 V2，V1 需要设备具备 BLE 硬件。 |
| CoverFragment | 未适配时 V2 缺接收器会选中 lambda-7，将本地化版本号 5.7.0 改为 5.9.0 提示升级。引导的当前无线版本使用中性值 0，点击“开始体验”走原版 lambda-9，清除两处引导标志后进入 `WearModeFragment("cover")`。原有隐私判断保留。 |
| 两版设置菜单与蓝牙关闭页 | 共 3 个入口只写私有偏好 `qph_home_version` 并经原 MainActivity 重开。防止 `SwiftToggleV2Opt` 进入先解绑再切换硬件的分支。启动被拒时恢复上次选择。 |
| SwiftImpl 和原版 JNI | 硬件能力仍由 `supports` 和 `transport` 处理，无正式版接收器时 V2 不可配对，`startPairWithLimit` 未替换为成功。 |
| Toasts | 复用六个重载解析的原版文案和图标，最终在主线程显示 APK 自带 `osui_transient_notification` 和 `osui_toast_y_offset`，资源不可用时退回 Android 文本提示。不启动缺失的 PICO VR Display 服务，不申请悬浮窗权限。 |

[主机测试与签名 DEX 检查](../tests/SwiftUiDexTest.java)覆盖版本值、分支、佩戴页与原始配对入口。Android 头显上的对话框层级、可见性、手柄操作和系统通知限制待[真机复测](verification.md#026-升级提示与佩戴页)。

## 0.2.7 存储、身高和电源

### 存储权限

按用户要求恢复 `READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE` 和 `requestLegacyExternalStorage=true`。目标 SDK 仍是原版的 29。未申请管理所有文件权限，未写入系统授权。以下行为已从签名后的 APK 和主机模拟核对，弹窗与实际文件访问范围仍需 Quest 验收。

| 位置 | 保留和适配的行为 |
| --- | --- |
| 正式版主页 | `SwiftMainFragment.onResume` 及 `showAvatar` 仍检查写入权限。AndroidX 单项申请走 `Activity.requestPermissions`。未授权时，每个主页窗口自动申请一次，窗口恢复只保存是否发起过申请。新窗口可再申请。系统拒绝或取消会保留主页和原版演示路径。权限结果在视图不可用时返回，由下一次恢复重新检查。 |
| 两版独立预览 | `AvatarActivity` 和 `SwiftAvatarActivity` 各自保留创建、加载、暂停、恢复四处检查以及创建时申请。系统返回空数组时按拒绝处理，只有独立预览关闭。原版 `unityplayer.SkipPermissionsDialog` 与这些 Android Activity 主动申请分开。 |
| 校准 | 仅在主页和 `SwiftVM` 初始化处把硬件调用失败等未识别状态按未校准显示。0 为未校准，1 为已校准，2 为校准偏移且需复核。保留原版对 1 和 2 的显示行为。仓库、SDK、JNI 的真实结果不变。演示使用原版资源，独立模式保留原有可见性条件。 |

[页面恢复适配](../swift/PatchSwiftRestore.java)给原本仅有带参构造的 `WearModeFragment` 增加公开无参构造。通过 AndroidX 的 Fragment 参数保存 `cover`、`main` 或 `setting`。首次引导确认仍去正式版主页，主页与设置页确认仍返回上一页。恢复窗口时，`CoverActivity` 检查容器里已恢复的页面，`SwiftActivity` 复用标有 `dev.qph.swift.home` 的主页。避免二次叠加引导、清掉佩戴页或再次执行入口动作。未确认的滚轮和佩戴选项在系统回收后是否保留，仍需真机核查。

### 应用内身高服务

[SwiftFitProvider](../swift/src/dev/qph/swift/SwiftFitProvider.java) 仅供带 Q3 的追踪器使用，未导出且不授予 URI 访问。保留原版拼写 `/fit_heath_data`，只接受 `Stature`。应用按包名、实现类、导出和 URI 授权状态核对组件。未注册时使用同一份应用私有配置。读取失败可以重读本地，已提交的写入失败时不重复提交。确认成功才发送本包内、不含数值的原更新通知，再更新原版 Unity 缓存和页面数据。身高配置不走通用选项接口。

原版正式版主页、预览和两处引导点击使用同一个 `HeightSettingsFragment`，保留 100 至 250 厘米的滚轮。原来未设置时读 0，滚轮初始 175 只用于展示，确认才保存。Unity 原有换算和未设置时的 1.7 米渲染默认值保持不变。新服务不提供体重、账号同步或完整 PICO Fit 功能。开发版的独立运动服务调用仍待适配。服务测试使用隔离的模拟 ContentResolver 和独立 JVM，不包含 Android Binder 跨进程实测。

### 电源状态

[SwiftPower](../swift/src/dev/qph/swift/SwiftPower.java) 从 Android `PowerManager` 获得省电模式，正常为 1、省电为 0、读不到为 −1。`SwiftService` 把原先对 PICO `powerlevel` 的监听改成非导出广播接收器，并在销毁时解除监听。保留原版发现逻辑，只有模式 1 满足其正常供电条件。主线程回调改用 Android 主 Looper。此项没有改动互联的电源上报，也没有改变正式版无线接收能力。缺接收器时不主动启动 V2 无线服务。

## 0.2.8 校准和预览

### 原版入口与 Quest VR

追踪器的引导、佩戴、配对、身高、设置、V1/V2 主页以及两处正式版模型预览仍在 Android 窗口内。仅内部 `dev.qph.swift.CalibrationActivity` 声明 Quest VR 类别。它使用 Hybrid 2、独立任务、`:service` 进程、非导出、无桌面入口。应用内显式广播和通知仍交给本应用的原版 `SwiftReceiver`。另一个 `com.pvr.swift` 和互联的 VR 游戏入口互不影响。

1. [DEX 修改](../swift/PatchSwiftCalibration.java)只在两条原有 V2 调用通过 `getCalibrationErrorCode()==0` 后转入 [CalibrationActivity](../swift/src/dev/qph/swift/CalibrationActivity.java)。保留两个 `showVST` 重载的原始参数。一次性请求对象存在本进程内，10 秒超时，重复调用、重建和无请求的启动均不能进入。进入后再查原版条件。
2. [校准显示](../native/calibration.c)使用标准 Android OpenXR 加载器、OpenGL ES 3 和 `XR_FB_passthrough`。创建 `LOCAL_FLOOR_EXT`，不支持时尝试 `STAGE`。两种都不可用则退出。按预测显示时间定位 VIEW 和 Touch aim，首个已聚焦、定位有效的透视帧被运行时接受后，在主线程再次复核原版条件及定位时效，才调用 `VSTPanel`。相机图像由系统合成，应用不读取相机画面。
3. [原版面板](../swift/src/dev/qph/swift/CalibrationViews.java)用原 View、图片、动画、帮助和安全提示。前方为原版页面栈，另有地面图层，位图只在上传结束后复用。低头判断从头显前向量求俯仰角，负角加 360°，原判断区间 180° 至 330° 保留。150 毫秒过期、姿态丢失和重定位都使旧输入失效。左右 Touch 射线控制原版控件，触发阈值 0.65，松开阈值 0.35，B/Y 返回。失焦、页面切换或松开前丢失命中取消手势。
4. 前方面板初值为前方 1.25 米、低于眼睛 0.10 米、宽 0.86 米。地面图宽 0.80 米、前移 0.32 米、离地 0.012 米。定位原点改变后重新放置。这些距离和触发阈值是工程初值，需戴头显对照字号、位置、低头、拖动和舒适度。
5. 保留原 SDK 的 `startCalibrate`、`stopCalibrate`、低电量、佩戴和断连处理，成功、失败与重试仍由原结果驱动。沿用 `hideVST` 中 `enterMode==1 && realCalib==1` 决定是否启动预览。未添加长按、单独试用或离线校准入口。

### 校准后的原版 Unity 窗口

[PreviewSession](../swift/src/dev/qph/swift/PreviewSession.java)接入主页内的 `SwiftAvatarFragment` 和独立 `SwiftAvatarActivity`。两处随 Unity 恢复，五处在暂停、隐藏或销毁前撤回采样。独立窗口获存储权限时，原版可能在暂停后直接退出进程，已将撤回移到这条分支之前。原存储申请与身高服务继续使用。按钮和自动采样分开处理。

- 两处原有“调整地面”按钮改由 [Quest 设置地面高度](quest.md#设置地面高度)处理。只有点击才请求系统设置，用户决定取消或确认。窗口返回后需要重新取得有效定位，不沿用旧地面。
- 只有窗口挂接、可见、聚焦、获得原存储权限，且 `getSwiftCalibState()==1` 和设备检查均通过时，才尝试 [窗口采样](../native/preview_xr.c)。必须实际枚举出 `XR_MND_headless` 及 `XR_KHR_convert_timespec_time`。该库没有渲染循环、图层、按键或打开 VR 的代码。固件未开放该能力、拒绝会话或不聚焦会导致窗口无法取得新数据。
- 同一单调时刻转为 XrTime，取得相对 LOCAL 的地面、头显和左右 Touch grip，另取双手在地面坐标系中的姿态。位置和方向都要求有效且正在追踪。地面不水平、失焦、重定位、切换窗口、超过 80 毫秒均不复用旧样本。按 Unity 更新顺序在同一线程最多合并 32 次关节地面读取及随后的头、手读取。任一手丢失时不返回一对有效手柄，保留可独立读取的有效头显和地面。
- [Unity 适配](../native/preview_android.c)只接管地面、头显和手柄。非预览委托原库，采样中没有有效头手会清空输出并返回失败。地面接口没有状态码，缺帧时继续用原 `getFloorHeightProp`，其缺省值不能视为 Quest 实测。其他 9 个接口包括骨骼仍解析到原库。没有脚、腰数据就没有可验收的完整模型动作。

### 原始输入与单位

原 `libil2cpp.so` SHA-256 为 `f06199e191e32f4862241b4a5a52226cad8742f017816787b3abf17c4fca41d6`。仅在文件 0x160d9e0 处将 P/Invoke 模块名 `libtracking` 等长替换为 `libqphposes`，12 个函数名与机器指令保持不变。原始 `libtracking.so` 是后者的直接依赖。Unity 场景、模型与元数据均保留。

| 数据 | 原版读取及当前处理 |
| --- | --- |
| 地面 | `SwiftDeviceInputReader.OnUpdateDevicePose` 在 0xa90258 逐关节减去地面 Y，单位米。采用地面原点在 LOCAL 内的 Y，不使用身高设置推算地面。 |
| 头显 | `SixDof` 原生大小 112 字节。原库 0xecec 将头部 Y 减地面 Y。Unity 在 0xa90558 调用头部接口后自己变换位置 Z、四元数 W 和 Z。适配层只减地面，保留原 XR 符号。 |
| Touch | `AlgoResult` 原生大小 368 字节。0xa90760 参数按 gLeft、gRight、left、right 排列，后两路位置由 Unity 用 1000、1000、−1000 作除数。原库四路均按毫米扣除地面。后两路提供 LOCAL 扣除地面后的毫米值，前两路直接用相对实际地面空间的毫米值。两种空间在水平位置和朝向上的差异需实测，未知置信度和速度没有推算。 |

[ARM64 运算回归](../tests/UnityPreview.py)使用同一组固定测试数据核对原库与适配输出，并执行上述 Unity 换算片段。该测试未启动 Unity 或追踪服务。
