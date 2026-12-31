# PICO 体感追踪器的官方算法与系统依赖

这份核查使用工作区内的 PICO OS 5.15.4 Sparrow b8046 完整 OTA 和其中的 `PvrSwift.apk` 2.0.5。**已核实官方库、九个 CPU 模型和原版应用的 C++ 兼容性。Quest 3 上的配对、标定、实时骨骼输出和游戏接收仍待验证。** [应用与姿态库探针](swift-xr.md) 单独记录了本机 ARM64 动态加载测试的范围。

## 重现提取和核查

在仓库根目录运行下列命令。需要 Python 3.9 以上、`dump.erofs`、`liblz4.so.1` 和支持稀疏文件的临时目录。工具只读取普通文件，通过 OTA 清单定位分区、按需展开 EROFS 数据块。操作不涉及设备或挂载分区。

```sh
export QTOOLS="${QTOOLS:-/tmp/qph}"
mkdir -p "$QTOOLS"
ota=5.15.4-202601232111-RELEASE-user-sparrow-b8046-d7d0a0c4ae.zip
python3 tools/swift.py "$ota" "$QTOOLS/PvrSwift.apk"
python3 tools/pico_stack.py "$ota" "$QTOOLS/pose" --swift "$QTOOLS/PvrSwift.apk"
manifest="$PWD/tools/pose.sha256"
(cd "$QTOOLS/pose" && sha256sum -c "$manifest")
```

[`tools/pico_stack.py`](../tools/pico_stack.py) 固定了这份 OTA 的 payload 清单 SHA-256，逐项校验所读取的 OTA 数据块和 31 个目标文件。它不验证整个更新包的签名。结果写到 `$QTOOLS/pose/report.json`，其中 `files` 为 24 个提取文件，`audit_only` 为 7 个仅作静态核查的服务文件，`runtime` 为提供 `--swift` 后的 C++ 对比结果。库的 `needed` 来自 ELF 的 `DT_NEEDED`，`strings` 仅表示二进制中存在这些字节。

| OTA 内容 | 构建时处理 |
| --- | --- |
| `/system_ext/lib64/` 中的 8 个 ARM64 库 | 7 个按 [打包清单](../tools/pose.sha256) 放进追踪器 APK 的 `lib/arm64-v8a/`。同名 C++ 运行库保留 APK 内原文件。 |
| `/system/etc/AlgSwift/s2/cpu/` 中的 9 个 `.bytenn` 模型 | 共 185,437,880 字节，原目录结构保存在 `assets/AlgSwift/s2/cpu/`。包含文件名标记为 2、3、5 个追踪器及足部的模型。 |
| `/system/etc/pxr/sensor/` 下的 6 份 `swift*.json.cpt` 和 `p5p_idlist_swift/SwiftHashIDlist.csv` | 原样提取到临时目录的 `pxr/sensor/`，未解密。当前打包清单不含这些文件。 |
| 3 个 init 配置、4 个系统客户端及服务库 | 记录哈希、服务声明、库依赖与接口线索，未安装或启动 PICO 系统服务。 |

原 APK 的 `libc++_shared.so` 和系统库文件整体哈希不同。两者导出的 2,195 个不同符号名一致，`.text`、`.dynsym`、`.dynstr`、`.rodata`、`.data` 五段的 SHA-256 分别一致。姿态、ByteNN、SNPE、共享内存和控制器跟踪库的强导入符号中，分别有 131、49、130、57、133 个名称与这组导出匹配。此核查支持复用 APK 自带运行库，未覆盖所有 Android 链接命名空间和动态加载路径。

## 配对数据经过哪些服务

* 应用中的 `libswift.so` 和 `libtracking.so` 按名称请求 `libtrackingclient.pxr.so`。后者提供 `startSwiftTrackerPairing`、`startTrackerPairing`、`GetSwiftImuData`、`SetRawTrackerImuCallback` 和 `GetBodyTrackingData`，直接依赖 Binder、`libpvrtrackingbuffer.so`、`libpvrtrackingcommon.so` 和 `libpxrshm.so` 等库。开发者版还涉及 Android 蓝牙与 `peripheral_service`，详见[开发者版核查](dk.md)。
* `libpvrtrackingservice.so` 中存在 `PXR::swift::MCUTracker`、`PXR::common::StationSwiftSDK` 的配对、校准和获取算法参数接口。它直接依赖 PICO 头部 IMU、相机与手柄读数客户端。另一个名称相近的库 `libtrackerclient.pxr.so` 含 `PicoStation-new`、`StartTrackerPairing`、`GetTrackerCalibration`、`GetTrackerInfoForAlg`。
* `stationservice.rc` 声明 `pvr.IStationService/PicoStation-new` 和 `android.hardware.station.IStation/default`。该服务、`pvrtrackingservice`、`sensorproviderservice` 都由 init 以 root 启动，后两者使用 camera 和 graphics 组。`libstationopticsservice.so` 引用 `/dev/spidev0.0`、`/mnt/vendor/factory/camera/6dof_camera_moduleId.json`、`/mnt/vendor/pvr/tracker/tracker_info_data.json`。这些硬件和出厂参数属于 PICO 设备，直接复制服务无法提供 Quest 3 的相机标定或匹配的无线接收端。正式版的接收条件见 [Quest 3 无线接口核查](quest-radio.md)。

## 姿态计算仍缺哪些输入

`libpico_controller_tracking.pxr.so` 直接依赖 `libAlgSwiftBodyPose.so`、`libtianti_shm_dynamic.so`、`libSNPE.so`、`libc++_shared.so` 等库。`libAlgSwiftBodyPose.so` 直接依赖 `libbytenn.so`、`libSNPE.so` 和 `libc++_shared.so` 等库。`libQnnCpu.so`、`libQnnSystem.so` 出现在库名字符串中，尚无实测证明使用哪种推理后端。

控制器库包含 `alg_controller_init_tracker`、`alg_controller_init_aicontainer`、`alg_controller_init_calibPara_tracker_with_sn`、`alg_controller_update_imu_tracker_with_head_length`、`alg_controller_update_all_image_with_head_with_sn`、`getAlgorithmTrackerResult` 等入口。还能找到 `SwiftTrackerPosePredictor::AddImageAndUpdatePose`、`SwiftBodyPosePredictor::PredictBodyPose` 和 `GetBonesResult`。姿态库提供 `AIContainer::getInstance`、`BaseRunner::setLatestImuData`、`getLatestResultWithPred`、`resetModelState` 等 C++ 符号。仅凭这些名称无法确定参数布局、单位、坐标系和对象生命周期。

控制器库还引用 `/system/etc/pxr/sensor/config/`、`swift_body_online.json.cpt`、`swift_tracker_online_sparrow.json.cpt` 与 `p5p_idlist_swift/SwiftHashIDlist.csv`，并包含初始化 ID 表失败的错误信息。APK 资源路径与原系统绝对路径不同。要验证实时解算，需确认官方运行库已正确读取模型和配置，取得有效校准参数、同步的头显姿态和追踪器 IMU，以及所选模式需要的相机输入。最后需在两版真实设备上确认位置、朝向和骨骼随动作变化，在断连后重新校准或恢复，并在 PC VR 游戏内核对同一动作。

## 从传感器数据到互联 10.6.6 的骨骼输入

PICO Unreal SDK 3.3.2 的[插件接口](https://github.com/Pico-Developer/PICO-Unreal-Integration-SDK/blob/b72181ea7d5aea4a8f8f53a013015d1c7e612859/UE_5.6/Plugins/PICOXR/Source/ThirdParty/PXRPlugin/PXRPlugin/Include/PXR_Plugin.h#L145-L154)分别提供 `Pxr_GetBodyTrackingImuData` 和 `Pxr_GetBodyTrackingPose`。[IMU 结构](https://github.com/Pico-Developer/PICO-Unreal-Integration-SDK/blob/b72181ea7d5aea4a8f8f53a013015d1c7e612859/UE_5.6/Plugins/PICOXR/Source/ThirdParty/PXRPlugin/PXRPlugin/Include/PXR_Plugin_Types.h#L1984-L2037)包括时间戳、温度和三轴陀螺仪、加速度计、磁力计读数。这是系统插件交给应用的结构，无法据此推断蓝牙通知或正式版无线帧的布局、量程和时钟。控制器库的 `CentaurEngine::AddTrackerImuData` 还接收头部数据和字符串参数。其导出签名可用 `aarch64-linux-gnu-nm -DC "$QTOOLS/pose/libpico_controller_tracking.pxr.so" | grep 'CentaurEngine::AddTrackerImuData('` 复核。

**互联需要额外的厂商接口。** 2026-12-27 离线检查了原版和本机重签的互联 APK。串流库包含 9 个身体和追踪器相关的 `xrGetInstanceProcAddr` 查询，覆盖姿态、算法参数、连接、电量、校准、型号、模式和跟踪状态。仓库的 Khronos 头文件和 [PICO 3.3.2 的 OpenXR 头文件](https://github.com/Pico-Developer/PICO-Unreal-Integration-SDK/blob/b72181ea7d5aea4a8f8f53a013015d1c7e612859/UE_5.6/Plugins/PICOOpenXR/Source/ThirdParty/PICOOpenXRLoader/include/openxr/openxr.h#L7875-L7969)均未声明这 9 个同名函数。两者声明的 `xrLocateBodyJointsBD` 接收跟踪器句柄并返回带标志的 `XrPosef` 数组。互联用实例、预测时间和结果缓冲区调用 `xrGetBodyTrackerPosePICO`，两者不能直接互换。这里仅比较头文件，未查询头显运行时。

在原版 ARM64 `libstreaming_server.so` 中，`GetBodyTrackingData`（0x5a8f34）成功分支循环读取 24 个记录，每个跨 240 字节。`Convert`（0x5a9190）从每个位姿起点加 8 字节处读取连续 7 个双精度数，依次转为位置 XYZ 和四元数 XYZW。下表中偏移均相对单个记录的起点。

| 静态核对的读取偏移（字节） | 与[官方 PxrBodyTrackingTransform 声明](https://github.com/Pico-Developer/PICO-Unreal-Integration-SDK/blob/b72181ea7d5aea4a8f8f53a013015d1c7e612859/UE_5.6/Plugins/PICOXR/Source/ThirdParty/PXRPlugin/PXRPlugin/Include/PXR_Plugin_Types.h#L2131-L2164)相符的字段 |
| --- | --- |
| 8、72 | 两个位姿的起点，对应 localpose、globalpose |
| 136、160、184、208 | 四组三维向量，对应速度、加速度、角速度、角加速度 |
| 232 | 32 位动作标记 |

同一 SDK 还有将版本号和动作标记放在位姿之前的 `PxrBodyTrackingRoleData`，不能按记录总长度判断格式。上述偏移只证明消费端读取方式。调用前仍需确认完整函数签名、角色顺序、坐标系、单位及时间基准，使用真实标定与动作对照验证。不把缺失或过期的姿态报为有效。

在项目根目录可用 GNU `binutils-aarch64-linux-gnu` 复核。工具只解出临时库并反汇编指定方法，先核对串流库 SHA-256。可用 `--header` 指定本机另存的官方 OpenXR 头文件。

```sh
python3 tools/check_body_api.py
python3 tools/check_body_api.py --apk "$QTOOLS/QPHConnect.apk"
```

## Sparrow 服务送入算法的 IMU 和时间

2026-12-27 新增[输入检查](../native/swift_input_verify.py)。用原 OTA 的 `system_ext` 提取两个已固定 SHA-256 的库，Unicorn 在临时内存中执行选定的 ARM64 指令。测试只运行事件组装、参数检查与时间运算片段，内存分配、向量扩容和服务单例用测试替身。没有运行设备服务、无线配对、头部位姿有效性检查或模型推理。

1. `libpvrtrackingservice.so` 的 `MCUTracker::processTrackerEvent` 在 0x10ae18 开始组装数组，0x10b5b4 调用 `ControllerSlam::updateTrackerImu`。用每个浮点数在内部事件中的字节偏移作测试标记，常规分支依次得到 60、24、28、32、36、40、44、48、52、56、76、80。内部偏移 84 的浮点值为 1 时，另追加 88、76、92、96、100、104。两种分支传 12 或 18 个 double 及一个独立的 64 位时间戳。**这些偏移仅描述该库中经过预处理的内存，不能用来解包开发版蓝牙通知或正式版无线数据。**
2. `libpico_controller_tracking.pxr.so` 的 `alg_controller_update_imu_tracker_with_head_length` 在 0x2c0a94 后区分数组长度不超过 8、两份头部数据的时间戳相等和继续处理三种路径。0x2c0c84 和 0x2c0f04 附近的计算将两个头部时间和追踪器时间均乘以 `1e-9`，再计算 `(t_imu - t0) / (t1 - t0)`。测试核对端点及区间内 25%、75% 的权重。短输入分支或同时间分支仅检查跳转位置，不能据此宣布其他输入一定有效。
3. 后续需确认真实传感器时钟与 Quest 头部姿态时钟的对应关系，再选择包围该次采样的两个有效头部位姿。BLE 回调时间只用于诊断接收间隔。未证实陀螺仪和加速度字段顺序、量程、坐标系及原版校准参数的对应关系，不能拿到包时间冒充传感器时间，也不能将 144 字节校准块当成 18 个 double 的动作数组。

使用[构建说明](build.md)中的 Unicorn 环境和 `dump.erofs`，在项目根目录运行 `python3 native/swift_input_verify.py`。使用 `python3 tests/run.py --pose-io` 可同时从成品互联 APK 复核上节的骨骼读取布局。

## 1.0 原厂运行条件

所给 P4U 5.15.4 只发现 s2 与对应姿态库。Neo3 5.13.7 b5902 另带 s1 的 s、f、w、w_p 四组模型，以及 `libAlgSwiftTracking.so` 和 `libAlgSwiftBodyPose1.0.so`。0.2.16 模块尚未加入 Neo3 的库和模型。在本地独立进程用原库读取原样 s1 文件，确认能进入 s 模型初始化，原厂运行时日志要求 DSP_FIXED8_TF，运行环境不足会触发原厂异常。不可将未经验证的初始化置于跟踪器主进程。

Quest 独立测试通过 SNPE 的 isRuntimeAvailable 查询。Neo3 运行库只有 CPU 可用，P4U 的运行库还报告 GPU 和 FP16 可用，两个版本的 DSP 当次均返回不可用。OpenCL 可用不能推断所有模型能运行。没有更改库、模型或系统设置。原厂运行库检查和输出真实校准姿态仍需分开验收。

Neo3 接收路径把每只的 144 字节标定块按 36 个小端 float 转成 double。传感器更新结构带本机同步时间、设备时间和 10 个 double。蓝牙到达时间尚未做时钟拟合。设备标定、使用者佩戴校准、有效的头手输入和最终骨骼不能互相替代。

### 0.2.17 的独立开发版测试

[测试程序](../native/dk_engine_probe.cpp)与[目录转换](../native/dk_engine_paths.c)只链接到单次离线程序。原始配置、模型、运行库字节不变。独立进程将 SNPE 运行时查询和构建选择指向可用的 CPU，检查创建次数、初始化和释放的返回值。在本地 Android ARM64 环境中，Neo3 运行库按 s、w、f、s 顺序完成四次初始化。w_p 文件有校验，未证明执行了这个模型。换 P4U 运行库的先前对照在 CPU 后端报 1006。此处没有加载系统追踪服务，也未通过真实头手同步、模型推理、佩戴校准或骨骼回传。复现见[构建说明](build.md#0217-原厂开发版文件)。

### 0.2.18 开发版输入和推理

以下只有离线实验，使用经摘要核对的 Neo3 b5902 库。测试程序不接收真实蓝牙数据，不启动系统服务，不写真实标定或上报游戏。两组实验互相独立。

**输入**。[Java 测试源](../tests/DkSensorVectors.java) 从固定的两套 27 字节合成帧经过应用的解码、原厂时钟拟合与 [96 字节输入写入](../swift/src/dev/qph/swift/DkSensorInput.java)，经标准输入交给[独立程序](../native/dk_sensor.h)。程序先检查固定格式和每个数值，拒绝其他内容。每条含两个 64 位纳秒值、温度、三轴角速度、加速度、磁场各一组。每次连接各用一份 36 个 double 的测试参数，绝不用作真实设备的标定。原厂服务连接、更新、断开调用点分别为 `f8538`、`f75c0`、`f9928`。双路各 1,000 帧，含设备时间回绕、单只重置并重读参数。单只重置后未加载参数的那一路拒绝更新，另一条仍可更新。退出前先移除所有输入，否则原库会拒绝释放。

**校准负例**。原服务 `f7724–f7790` 从两个头显记录中选时间更近者，距离相等时用第二个。匹配失败或选中时间为零就拒绝，不从 IMU 估计头姿。96 字节输入和 64 字节头姿在 `f7850` 交给 `algRecordImuData`。结束站立、下蹲、动态阶段分别调用 `algAlignImu2HMD`、`algCalibI2SPose`、`algIdentifyImuRole`。每只非零返回值转换为相应错误位，相同身体部位会另报错。原始界面将 0 当成功，−1 终止，带 0x40 标志的错误单独处理。固定的静止数据用于验证失败路径。30 或 99 条站立记录返回 7，100 条返回 1，101 条和 600 条进入后续检查返回 2。单独测试下一步可返回 0，动态识别仍返回 4。未校准时 `algGetImuData` 读取 0 到 23 项可返回 0 并填零，越界 24 返回 4。动态识别失败后第 0 项甚至能读到非零时间。不可据此报告有效脚位。

**推理**。[独立调用](../native/dk_inference.h) 使用原厂 `BaseRunner`、`AsyncPicoNNRunner` 入口。模式 0 传 12 和 36 个 float，模式 1 传 18、54 和 9 个 float。异步线程首次排队未就绪时只用同一时间和输入限时重试。每一帧等待对应时间戳、检查真实 `SNPE::execute` 完成计数、4 个附加值及 216 个数构成的 24 个三阶矩阵。[旋转检查](../native/dk_rotation.h) 验证有限性、正交性和正行列式。每轮三进程各运行两个模式、各 8 帧。两组输入相同，第三组从第 5 帧起改变一个加速度分量。两组控制的汇总重复一致，变化组在两个模式都从第 5 帧起有差异。不能把这项测试解释为原厂已按真实用户校准、跟踪或回传 24 个关节。
