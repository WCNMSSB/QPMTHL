# 从原版 APK 和 OTA 构建 Quest 3 实验模块

本项目用原版 PICO 互联 10.6.6 和 PICO OS 5.15.4 内的 PvrSwift 2.0.5 生成两个本地签名的 APK，再封装为 Magisk 模块。以下命令都在项目根目录运行，无需连接头显。构建和测试不执行安装、刷写、授权或重启。

## 1. 核对本地输入

项目根目录只放一份匹配 `5.15.4-*.zip` 的 PICO 完整 OTA。构建脚本会选择首个匹配项。保持文件名不变，按以下命令核对两个原文件，预期均显示 `OK`。

```sh
sha256sum -c <<'HASHES'
8b4d9b26504d7f7fe29ced3617d4a123ee268a3e89262ee8f4ff4ea94701fb29  互联_10.6.6.apk
b52a95eac0e6251e3cf6adb55cc4092f11aa7c46761fd9d09989ccee45579cf3  5.15.4-202601232111-RELEASE-user-sparrow-b8046-d7d0a0c4ae.zip
HASHES
```

Quest 3 固件只用于[平台核查](quest.md)，构建无需该 ZIP。从 0.2.17 起还需要 [Neo3 1.0 文件](#0217-原厂开发版文件)，可选择本地 ext4 镜像或含有相同原厂文件的已校验模块。

## 2. 准备工具链

推荐使用 64 位 Linux，启用 UTF-8。需要 Python 3.9 以上、JDK 17、`dump.erofs`、`liblz4.so.1`、Android SDK Build Tools 和支持 API 34 的 Android NDK。默认测试还需要主机 C 编译器、`sh` 和 `sha256sum`。本地提取已用 Python 3.12 和 erofs-utils 1.7.1 验证。临时文件系统应支持稀疏文件和运行测试程序，另预留数 GB 工作空间。提取时最大的临时镜像逻辑长度约 4.9 GB。

以下是 Ubuntu 24.04 x86-64 的配置示例。先安装 [Android 命令行工具](https://developer.android.com/studio#command-tools)，按实际位置调整 SDK、JDK 和 NDK 路径。已有对应组件时可跳过安装命令。

```sh
sudo apt-get install python3 python3-venv openjdk-17-jdk-headless erofs-utils liblz4-1 build-essential
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
sdkmanager "build-tools;34.0.0" "ndk;27.2.12479018"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
export PATH="$ANDROID_HOME/build-tools/34.0.0:$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
export QPH_CC=aarch64-linux-android34-clang
export HOST_CC=cc
export QTOOLS="$HOME/.cache/qph-quest3"
export ANDROID_JAR="$QTOOLS/android.jar"
export R8_JAR="$QTOOLS/r8"
mkdir -p "$QTOOLS"
command -v java javac keytool aapt aapt2 apksigner zipalign dump.erofs "$QPH_CC" "$HOST_CC"
python3 -c 'import ctypes; ctypes.CDLL("liblz4.so.1")'
```

`QPH_CC` 用于编译 Android ARM64 版本，`HOST_CC` 用于生成能在当前主机执行的测试程序。完整 NDK 默认使用自带头文件。单独配置编译器时，可将 `QPH_NDK_INCLUDE` 指向同一 NDK 的 `sysroot/usr/include`。如果签名器不在 PATH，可通过 `APKSIGNER` 指定命令。构建和测试均使用 Python 断言，保留正常解释模式，关闭 `PYTHONOPTIMIZE`。

## 3. 拉取固定版本的依赖

```sh
python3 tools/deps.py
```

[`tools/deps.py`](../tools/deps.py) 和 [互联构建脚本](../connect/build.py) 从 Google 与 Maven Central 获取下列文件，并按代码中的 SHA-256 校验。离线构建时，可将已验证的缓存复制到相同位置，再运行这条命令复核。

| `$QTOOLS` 下的路径 | 用途 |
| --- | --- |
| `platform`、`android.jar` | Android 34 ext7 r03 平台 ZIP 和从中提取的 API 库 |
| `r8` | R8 8.5.35 的 D8 编译器 |
| `xr` | Khronos OpenXR Android Loader 1.1.46 AAR |
| `dexlib/` | dexlib2 2.5.2、Guava 27.1-android、jsr305 3.0.2、failureaccess 1.0.1 |

若缓存或输入摘要不符，先核对版本和下载完整性。要复现全新构建，可换用空的 `QTOOLS` 目录，同时更新 `ANDROID_JAR` 和 `R8_JAR`。不要将过期的已编译文件带入新目录。

## 4. 构建并核对产物

```sh
export QPH_NEO_SYSTEM=/path/to/neo3-5.13.7-system.img  # 或改用 QPH_NEO_KIT 指向已校验模块
python3 tools/build.py
sha256sum dist/QPH-Quest3-0.2.29-experimental.zip
aapt dump badging "$QTOOLS/QPHConnect.apk" | grep -E '^(package|launchable-activity):'
aapt dump badging "$QTOOLS/QPHTracker.apk" | grep -E '^(package|launchable-activity):'
```

首次构建会从 OTA 提取并校验 `PvrSwift.apk` 和 [官方姿态库与模型](pico-stack.md)，随后编译两个应用的 DEX、应用内 OpenXR 适配器和姿态库版本探针，重建清单，签名并核验 APK。完整构建请省略 `--reuse-compiled`，该选项会直接使用缓存的互联 DEX 与本地编译的原生库。

| 模块内路径 | Android 包名 | 预期版本 |
| --- | --- | --- |
| `system/app/QPHConnect/QPHConnect.apk` | `com.picovr.picostreamassistant` | 10.6.6 |
| `system/app/QPHTracker/QPHTracker.apk` | `com.pvr.swift` | 2.0.5 |

两款应用使用各自的原版包名。追踪器启动组件 `com.pvr.swift/.MainActivity` 也可以写作 `com.pvr.swift/com.pvr.swift.MainActivity`。两种形式均需核对原包名和 Java 入口类。

签名材料默认保存到 `$HOME/.local/share/qph-signing/`，可通过 `QPH_SIGNING` 改为其他私有目录。首次构建生成 `local.p12` 和 `password`。后续更新请沿用同一组文件，避免签名不一致。请将两者保存在工作区和分发包之外。修改后的 APK 使用本地证书，不具备 PICO 原签名身份。不同密钥或工具链可能产生不同的 ZIP 摘要。构建结束时打印的 SHA-256 应与本次生成文件的 `sha256sum` 一致。

## 5. 在构建主机上验证

```sh
python3 tests/run.py
```

默认测试用合成数据检查开发版蓝牙 GATT 交互，用测试加载器检查 OpenXR 转发、手柄绑定和错误返回。它还会从成品 ZIP 解出两个 APK，核验签名、包名、DEX、未压缩原生库的 16 KiB 文件偏移对齐、44 个 OpenXR 导入、保留的原版资源、7 个官方库和 9 个模型。脚本在临时目录模拟 Magisk 安装、机型不符、同名包冲突及文件损坏。只复核现有包时可运行 `python3 tests/run.py --package-only`。这仍需原版互联 APK、`$QTOOLS/PvrSwift.apk` 和 APK 检查工具。

可选的 JNI 测试通过 ARM64 指令模拟核对原版库在缺少 PICO 系统客户端时的返回值。

```sh
python3 -m venv "$QTOOLS/test-venv"
"$QTOOLS/test-venv/bin/python" -m pip install unicorn==2.1.4 pyelftools==0.32
"$QTOOLS/test-venv/bin/python" tests/run.py --package-only --swift-jni
```

仅在具有本地 Android ARM64 运行环境、可执行的 `/system/bin/linker64` 和相应 Android 系统库时，再运行下面的动态测试。它会调用 `native/connect_ziptest.py` 和 `native/swift_ziptest.py` 直接加载成品 APK 内的库，还需 `llvm-nm` 或 `aarch64-linux-gnu-nm`。普通 Linux 交叉编译环境可跳过。

```sh
python3 tests/run.py --android-host
```

## 能验证到哪一步

脚本通过可证明构建产物符合上述文件、接口和模拟行为检查。模块安装条件限定在完成启动的 Quest 3 `eureka`、Android 14（API 34）、`arm64-v8a`，挂载两个应用、互联目录内的性能面板字体与追踪器目录内的 1.0 原厂输入文件。实际无线接收、姿态模型初始化、校准和游戏画面都需要单独验收。开发版的 GATT 模拟测试与正式版的无线协议分属不同路径。姿态探针读取版本号，未向算法输入真实设备数据。验收步骤与已知限制见[开发版蓝牙](dk.md)、[正式版无线接口](quest-radio.md)、[姿态库探针](swift-xr.md)、[互联与 PC VR 串流](connect.md)。


## 6. 可选姿态接口检查与发布

`--pose-io` 用 GNU `aarch64-linux-gnu-objdump` 核对成品互联的骨骼记录读取布局，用 Unicorn 执行本地 PICO OTA 中的事件打包和时间运算片段。需原始 PICO OTA、`dump.erofs`、`liblz4.so.1` 和上文的 JNI 虚拟环境。可与 `--swift-jni` 合用。本机具备 Android ARM64 环境时可追加 `--android-host`。

```sh
"$QTOOLS/test-venv/bin/python" tests/run.py --swift-jni --pose-io
python3 tools/release.py
(cd dist && sha256sum -c SHA256SUMS)
```

当前版本的构建、测试、只读核对和发布脚本使用 0.2.29。发布脚本校验 ZIP 内模块信息与源码相符，生成源码归档、`SHA256SUMS` 和对应版本的独立清单。历史版本用各自的 `SHA256SUMS-版本号` 复核，复现时将对应源码包解到独立目录。请勿覆盖正在开发的工作区。

0.2.6 起，成品检查用 JDK 17 和构建时的 dexlib2 依赖读取签名追踪器的 DEX，核对引导、隐私、佩戴页、版本菜单和 JNI 配对入口。默认测试还会在隔离的 Android 测试替身中验证跨进程设置、切换失败恢复及 OSUI 提示。可另运行 `python3 tools/check_v2_radio.py` 比对用户提供的两份 OTA，所需额外工具见[无线核查](quest-radio.md)。

0.2.7 增加 [Swift 存储权限与校准显示](../swift/PatchSwiftAvatar.java)、[身高服务](../swift/PatchSwiftFit.java)及[佩戴页窗口恢复](../swift/PatchSwiftRestore.java)。`swift/build.py` 一并编译 `swift/PatchSwift*.java`。签名成品测试将存储权限、旧版存储兼容选项和目标 SDK 与原 APK 对照，检查身高服务的可见范围，并核对请求从 AndroidX 到系统 API 的调用。测试替身仅在单独的主机测试目录编译。

### 0.2.8 校准与预览构建

[追踪器 DEX 适配](../swift/PatchSwiftCalibration.java)处理原版校准、窗口预览和两处地面按钮。`swift/compile-only/` 仅为 Java 编译提供原版接口签名，D8 不打包这些桩。签名后再次检查两个 DEX 的类集合、原版入口及真实回调。互联和追踪器各自打包 Khronos OpenXR 1.1.46 ARM64 加载器。

[原生构建](../native/swift_xr.py)从校验过的 AAR 中取 Android 平台头和加载器，先核对原版 `libtracking.so` 与 `libil2cpp.so`，再编译 `libqph_calibration.so` 与 `libqphposes.so`。后者依赖原始追踪库。编译原生代码后请完整重建，避免复用旧库。成品检查要求 25 个 ARM64 库、窗口预览没有图层提交接口、原版 1,528 个资源和库文件中仅一个 P/Invoke 模块名发生等长替换。

默认测试还在主机执行原版 View 的接入逻辑和 16 组模拟 XR 流程。`--swift-jni` 另将 [C 测试](../tests/SwiftPreview.c)的固定合成记录送入[原版 ARM64 换算检查](../tests/UnityPreview.py)，对照 IL2CPP 字段、结构大小、地面偏移、方向和单位。该步骤依赖上文的 Unicorn 与 pyelftools。模拟数据、测试程序和原始固件不随模块分发。源码需要同一套工具链及本人原有签名材料才能复现相同摘要。


### 0.2.10 互联面板字体

[字体工具](../tools/connect_font.py)在每次打包时从所给 PICO OTA 单独提取 `/system/fonts/PICOSansSC-Regular.ttf`。即使已缓存 PvrSwift 和姿态输入，也需保留原始 OTA。安装包将字体放在 `system/app/QPHConnect/PICOSansR.ttf`，与互联 APK 一起只读挂载。字体未注册到 Android 字体列表，源码包不包含它。原版 APK、原始串流库、改好路径的串流库、原版图标字体和主字体均核对摘要。

`--android-host` 通过 [独立 ARM64 测试](../tests/ConnectPanel.cpp) 在成品库中运行真实面板构造函数和两次 ImGui 图集生成。测试只在独立进程调用字体部分，未创建 Binder 服务、GLES 或串流会话。模拟安装还会移除或损坏字体以检查安装器能否拒绝不完整的包。

### 0.2.11 双眼和校准诊断

从源码重新生成 DEX 和 OpenXR 库。主机回归覆盖 [双眼投影](../native/test_stereo.h)、原层保留和失效样本清除。加上 `--android-host` 后用 [APK 内的实际适配器](../native/connect_ziptest.py) 和独立的模拟运行时复测。模拟库与测试程序不进 APK。构建检查另核对原校准入口和诊断标记。

### 0.2.12 上下视角

版本号 14。改动位于互联 OpenXR 适配器及其测试，沿用相同的 APK、固件和签名输入。与 0.2.11 对比，互联内仅适配器内容变化，追踪器和字体完全相同。

### 0.2.13 视频颜色与串流产品名

版本号 15。适配器新增 Android NDK 的 EGL、GLESv3 标准依赖。主机普通 `--test` 无需图形库。可另跑 [Mesa 离屏验证](../native/README.md#0213-双眼视频颜色)。签名成品检查脚本会独立创建用于模拟的两份图形库，只用于临时测试进程，不进模块。

### 0.2.14 Touch 手柄握把

版本号 16。主机和成品 ARM64 测试均加载 [握把位置适配](../native/connect_grip.h)。原版提供一个指向用的姿态，运行时额外创建同一动作集内的握把动作和左右手空间。独立回归还会核对互联查询与确认跳转的追踪器包名。模块使用与 0.2.13 相同的两份原 APK 输入和签名。

### 0.2.15 原包名和 1.0 快速传输

版本号 17。追踪器清单、资源、服务权限、Android 显式组件、互联查询、操作脚本和安装冲突检测一起恢复原包名。成品校验包括确认页、跳转参数、仅限同签名互联的 DK 服务、原版校准按钮和 VR 生命周期。独立测试包安装需保证系统确实刷新两款应用的清单，旧系统应用的只读临时挂载无法完成这项变更。

### 0.2.16 断电回连与升级

模块版本号 18，互联和追踪器的 Android 版本号分别为 1000606001、200005046，显示版本保持 10.6.6 和 2.0.5。与 0.2.15 同签名的本地发布使用已核实的旧版两个 APK 摘要允许升级。构建时若证书不同则关闭这一例外。安装器还可识别与本次成品逐字节相同的用户区版本，拒绝其他同名包、分包及两包对调。不会卸载用户应用。用户区包和模块同时存在时，启动后由 Android 决定活动安装，需另核对实际摘要和字体。卸载模块不会自动降级用户区应用。

`python3 tests/run.py --android-host --swift-jni --pose-io` 检查签名成品、服务私有性、GATT 恢复、DK 模式和传感器计数。可另用 `python3 native/dk_input_verify.py /path/to/libpvrtrackingservice.so` 对照 Neo3 5.13.7 的 DK 接收指令。后者需要对应原厂库和 Unicorn，未把该库加入模块。

### 0.2.17 原厂开发版文件

模块版本号 19，互联和追踪器的 Android 版本号分别为 1000606002、200005047。显示版本不变。同一证书构建时安装器可识别本地 0.2.15、0.2.16 的两款测试 APK 和本版完全相同的 APK。实际活动版本仍需核实。

两种输入任选一种。构建时优先读取明确指定的参数，其次是 `QPH_NEO_SYSTEM`、`QPH_NEO_KIT`，最后才尝试同版本本地模块。请单独保留输入包，输出目录不要覆盖唯一副本。

- 用 [Neo3 5.13.7 b5902](dk.md#样本与依赖) 的 ext4 system 镜像和 e2fsprogs 的 `debugfs`，只读提取[摘要清单](../native/dk_neo.sha256)所列文件。检查服务库仅用于指令对照，不装入模块。
- 或用 `python3 tools/build.py --neo-kit /path/to/verified-experimental.zip`。仅读取指定的 13 个数据文件并逐一验摘要，原包里的程序和脚本不会被执行或复用，测试程序从源码编译。原版互联和 P4U 固件仍需单独提供。

```sh
# 只核对库和模型
python3 native/dk_engine_verify.py --module dist/QPH-Quest3-0.2.17-experimental.zip --verify-only
# 以下需本地 Android ARM64、NDK 和 /system/bin/linker64。第一条还需 JDK 和 Unicorn
python3 native/dk_engine_verify.py "$QPH_NEO_SYSTEM" --vectors --repeat 3
python3 native/dk_engine_verify.py --module dist/QPH-Quest3-0.2.17-experimental.zip --repeat 3
```

成品测试先核对原厂文件，再用同工具链编译测试程序并与包内文件逐字节比对。单次程序有 30 秒自限时，父进程另限时 35 秒。环境差异、运行超时和异常退出均不计通过。此流程无需 ADB。

### 0.2.18 输入与推理回归

模块版本号 20。两应用版本号分别为 1000606003、200005048，显示版本不变。升级检查扩展到三组已经核实的同证书 0.2.15、0.2.16 和 0.2.17 应用。仍不接受未知来源的同名 APK。保留全部原件与已归档版本。

```sh
# 原厂指令对照需要镜像与 Unicorn。以下命令均无需真机
python3 -B native/dk_engine_verify.py "$QPH_NEO_SYSTEM" --vectors --sensors --inference
python3 -B native/dk_engine_verify.py --module dist/QPH-Quest3-0.2.18-experimental.zip --sensors --inference --repeat 3
python3 -B tests/run.py --android-host --swift-jni --pose-io
```

`--sensors` 用 JDK 编译原桥接源与独立的合成输入程序，串接两路时钟与出厂格式测试。一轮输入 2,000 帧，另核对原厂库校准边界和失败后的行为。`--inference` 独立运行两种推理模式，连续两次固定输入和一次单分量变化。两个测试各自启动全新进程，没有将无效的佩戴结果送进推理。仅用 `--verify-only` 不会执行程序。


### 0.2.19 应用输入进程与模块文件

模块版本号 21，两应用 Android 版本号分别为 1000606004、200005049，显示版本保持 10.6.6 和 2.0.5。同一开发证书构建时，安装器接纳已核实的 0.2.15 至 0.2.18 用户区测试 APK。本版本保留全部旧归档。

构建会重新编译 [输入程序](../native/dk_stream.cpp)，将它和 13 个固定摘要的库、模型文件放入 `system/app/QPHTracker/dk/`。`qph-dk-input` 在 ZIP 中为 0755，安装器在递归设置普通文件权限后再次赋予它 0755。程序和数据摘要一并写进追踪器签名 APK 的 `assets/qph/dk-runtime.sha256`。应用每个新输入会话都先在后台核对这份清单，再通过私有管道传入该次连接的出厂参数和有效帧。文件缺失、摘要不符或执行受限时停用该次输入，不使用其他路径或权限。单装 APK 不会提供这组模块文件。

独立合成测试仍在 `dk-test/dk-engine-test`，不设执行位，不从开机或模块按钮运行。原厂 Android 系统服务仍只用于本地对照，未加入模块。`--neo-kit` 兼容旧 `dk-test/` 数据和新版应用目录，但遇到两套并存或混合缺失会拒绝。

```sh
python3 -B tools/build.py --neo-system "$QPH_NEO_SYSTEM"
python3 -B native/dk_engine_verify.py --module dist/QPH-Quest3-0.2.19-experimental.zip --stream
python3 -B tests/run.py --android-host --swift-jni --pose-io
python3 -B tools/release.py
(cd dist && sha256sum -c SHA256SUMS)
```

`--stream` 核对本地重编译程序与模块字节一致，检查两路 1,000 帧输入、12 组协议情形和应用 Java 所有者的启动、取消、应答、超时、替换及释放。Java 测试需要 Android API 编译库。整包回归还用模拟蓝牙栈串接实际 `Peripheral` 和输入所有者，覆盖档位、参数、断链、回连与过期。所有输入均为测试生成，设备侧的执行权限、应用沙箱、真实采样、头姿和校准仍须实测。

`tools/check_quest.py` 对本版除活动 APK、字体和启动组件外，还检查这组运行文件的摘要和执行位。它只读文件，不运行原厂输入程序。使用较旧版本时请显式传入对应 ZIP。


原镜像输入的 `--vectors` 还会运行 [1.0 校准头姿的指令对照](../native/dk_head_verify.py)。可单独对 Neo3 b5902 的 `libpvrtrackingservice.so` 运行该脚本，核对头姿选择、字段顺序、阶段关闭和错误返回。它只执行所选方法，匹配器、互斥锁和实际算法调用均由测试替身处理。


### 0.2.20 连接状态桥

模块版本号 22；互联 Android 版本号 1000606005，追踪器 200005050，显示版本仍为 10.6.6 和 2.0.5。两款必须配套更新，协议 2 不把旧客户端的路数转成设备列表。安装器在相同开发证书条件下接纳固定摘要的 0.2.15 至 0.2.19 用户区测试版；保留旧归档。原版资源、串流库（字体路径除外）、伽马和手柄适配不变。

```sh
python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.19-experimental.zip
python3 -B native/connect_body_verify.py
python3 -B tests/run.py --android-host --swift-jni --pose-io
python3 -B tools/release.py
```

`--pose-io` 新增对签名互联原库的 ARM64 状态通知与校准路由验证。`--android-host` 的互联 APK 检查还运行签名包实际 JNI 入口，覆盖 ID 保真、断开及错误数组。普通主机回归检查旧协议、UID/签名、过期消息、心跳释放及 Java 原生库缺失/旧 JNI 条目。任何离线检查都不代替电脑 Dashboard 或真人校准。


## 0.2.21 校准阶段与头姿

两款 APK 的登记版本为 `1000606006` / `200005051`，模块版本码为 23。输入原厂文件和签名策略不变，安装器可核实同证书 0.2.15 至 0.2.20 的精确 APK 摘要。新管道为 `QDK2`，Messenger 为协议 3，需两包和原厂输入程序配套。

`tests/run.py --android-host --pose-io --swift-jni` 包含新增阶段管道与页面异步回调模拟、原厂算法不足量采样负例、实际 ARM64 控制器测试及签名 DEX 原方法逐指令比对。`native/dk_calibration_verify.py` 单独执行固定摘要 Neo3 服务的 36 种切换；算法、容器、锁、日志和内存分配是明确的测试替身，只核实服务分派和结果规则，不构成真人校准证据。


### 0.2.23 性能策略与校准窗口恢复

模块版本号 25，两应用 Android 版本号为 1000606008 和 200005053。沿用原包名、原资源和开发证书，并将已核实的本地 0.2.22 APK 加入升级核对。同版本号的未知 APK 仍需按摘要核实。

性能策略通过原 Binder 事务 25/26、应用私有持久配置和原广播接到原设置页。频率事务 27/28 独立控制原设备命令。BLE 测试覆盖策略保存及重建、全局追踪关闭、正常请求、拒绝、掉线和频率应答，配置开关亮起不代表已测得采样率改善。

校准 Activity 将失败和主动退出分别回调，原卡片在启动拒绝、到达超时、视图或原生失败后恢复原 Dialog。恢复要等待 XR 会话释放，晚到 Activity 与旧回调不能恢复已取消的窗口。默认先尝试透视，失败后需要关闭原窗口并重新点校准才重试。测试覆盖原关闭监听一次消费和同一管理器重新开始。

`python3 native/calibration_android_test.py` 使用本地 Android ARM64 环境验证 JNI 查找失败和共享显示清理，`--android-host` 整包测试一并调用。

成品测试解析实际 DEX 的启动调用链、native 方法完整声明、视频和头姿消费，并核对 ELF 的三个真实 JNI 函数定义。原生固定阶段日志用于定位启动失败，不记录设备和动作信息。本版只离线构建，不执行安装、权限选择或重启。


### 0.2.24 互联窗口尺寸

模块版本号 26，两款 APK 的 Android 版本号为 1000606009 / 200005054。追踪器本版只提升清单版本，其 DEX、资源、原生库及 DK 文件与 0.2.23 一致。互联新增 `connect/PromptWindow.java`，由三个原提示 Activity 在 `setContentView` 后调用；六个 2D Activity 的清单分别设定明确的 dp 初始尺寸。默认验证会编译真实 API 34 helper，用隔离 View 替身验证原卡片的布局/附着/缩放；签名 APK 还核验二进制清单尺寸单位、DEX 中三处调用及原页面和按钮指令保留。原资源逐字节检查继续保留。

同证书安装白名单增加已经发布的 0.2.23 两个 APK 摘要。保持证书门槛，未知来源、跨包摘要和分包仍拒绝。构建无需头显，完整命令可使用 `python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.23-experimental.zip`。不要用未打包的新版本路径替换唯一原厂 DK 输入。

### 0.2.25 桌面尺寸与 2D 窗口重排

模块版本号 27，两款 APK 的 Android 版本号为 1000606010 / 200005055。互联 `DesktopActivity`、`SplashActivity` 的清单默认外窗按原视频加工具栏公式和 Quest 3 固件密度 200dpi 改为 1536×912dp；六个 2D Activity 增加 `android:resizeableActivity="true"`。连接页 1200×800dp、手柄/校准/授权提示 960×720/960×540/960×640dp 与 0.2.24 相同；追踪器只提升清单版本。没有改视频渲染、OpenXR、原布局资源、DK 运行文件或字体。`tests/test_connect_window.py` 核对公式、低宽分支、560dpi 单位和清单；`tests/run.py` 核对签名 APK 的六套尺寸、单位、重排标志和安装白名单（新增 0.2.24 两包摘要）。完整命令可用 `python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.24-experimental.zip`。网页文档中的面板上下限来自 Meta 的 2D 面板说明，仍需头显实测。

### 0.2.26 连接电脑主页默认尺寸

模块版本号 28，两款 APK 的 Android 版本号为 1000606011 / 200005056。追踪器仅提升清单版本；互联只把 `MainActivity` 的清单 `<layout>` 默认外窗从 1200×800dp 改为 1120×720dp，其他尺寸、重排标志、提示缩放、Java、资源、原生库、OpenXR、DK 文件和字体不变。这个值是原版 `MainActivity.resizeWindow` 在 `onResume` 请求的 1400×900px 按 Quest 3 固件 200dpi 换算出的稳态尺寸，也正好是原页面 1120×720dp 内容卡片的大小；Quest 上原 `DeviceUtil.j` 请求不执行，因此固定到清单默认。同证书安装白名单追加 0.2.25 两包摘要。构建命令 `python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.25-experimental.zip`。测试继续核对六套清单尺寸、53 项 Python 单测、原提示调用/按钮及安装升级模拟。

### 0.2.27 头显实测配对页默认尺寸

模块版本号 29，两款 APK 的 Android 版本号为 1000606012 / 200005057。追踪器只提升清单版本；互联把 `MainActivity` 默认外窗改为用户手动调好的 **1423×917px = 1138.4×733.6dp**，并把 `DesktopActivity`/`SplashActivity` 改为用户手动调好的 **1944×1200px = 1555.2×960dp**（均为 200dpi，density 1.25）。0.2.26 的 1120×720dp、0.2.25 的 1536×912dp 成品保留。其余 2D 尺寸、重排标志、提示缩放、原资源、Java、原生库、OpenXR、DK 文件和字体不变。测试需解码 aapt2 的 1/128dp 分数编码；`tests/test_connect_window.py` 与 `tests/run.py` 已覆盖。同证书安装白名单追加 0.2.26 两包摘要。构建命令 `python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.26-experimental.zip`。

### 0.2.28 1.0 校准回到正常窗口

模块版本号 30，两款 APK 的 Android 版本号为 1000606013 / 200005058。追踪器清单删除 `dev.qph.swift.DkCalibrationActivity` 及其 VR 类别；V1 `DkCalibrationUi.show` 不再把原卡片移入 VR Activity，而是显示 `CalibrateManager` 原 Dialog。`DkCalibrationActivity` Java 类和原生库导出暂时保留但不再有调用路径；2.0 `CalibrationActivity` 的 VR 光学校准不变。互联只提升清单版本，0.2.27 的窗口尺寸保持。构建命令 `python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.27-experimental.zip`。

### 0.2.29 互联窗口及 1.0 连接、校准

模块版本号 31，互联 1000606014，追踪器 200005059。安装测试增加已核验的 0.2.28 版本和两款应用错配的拒绝用例。互联清单采用[本次两个可见窗口的实测尺寸](connect-window-audit.md#0229-采用的-quest-3-双窗口实测值)。`tests/run.py` 从签名 APK 读取实际单位与数值，按 200 dpi 换算并核对窗口帧。追踪器构建把 `native/dk_window_head.c` 编译进 `libqph_calibration.so`，新增普通窗口头姿接口，原厂库和模型输入不变。

```sh
python3 -B tools/build.py --neo-kit dist/QPH-Quest3-0.2.28-experimental.zip
python3 -B tests/run.py --android-host --swift-jni --pose-io
python3 -B tools/release.py
(cd dist && sha256sum -c SHA256SUMS-0.2.29)
```
