# 互联 10.6.6 的 Quest 适配

输入为用户提供的 `互联_10.6.6.apk`，SHA-256 为 `8b4d9b26504d7f7fe29ced3617d4a123ee268a3e89262ee8f4ff4ea94701fb29`。以下记录静态检查和适配范围，真机启动与串流的实测进度见[验证记录](verification.md)。

| 原 APK 中的位置 | 适配和限制 |
| --- | --- |
| `AndroidManifest.xml` | 包名为 `com.picovr.picostreamassistant`，目标 API 34，原声明 `android.uid.system`。移植版使用普通应用身份。入口为 `.ui.MainActivity`，游戏入口为 `com.picoxr.streaming.deviceservice.StreamingGameActivity`，位于 `:deviceservice` 进程。 |
| `classes.dex` 的 `DeviceUtil.c`、`AppUtil.supportAutoConnect`、`m2.f.t` | 原有三处读取硬件序列号。前两处采用应用自己的缺省分支，不打开 PICO 专属自动连接。设备信息使用本应用私有的随机安装 ID、Android 型号和系统版本。清除应用数据会更换安装 ID，可能需要重新连接。 |
| `BroadcastEventReceiver`、`StreamEventReceiver` 等 | 10 处动态广播注册在 API 33 及以上显式设为不对外导出。保留原有发送权限及处理线程。普通应用仍无法提供 PICO 账号、系统窗口管理、专属驱动等服务。 |
| `d.c.a`（Wi-Fi 信息读取） | Quest 实测缺少 `getWifiGeneration`、`txBadRate`。改用 Android 的 `getWifiStandard()`，保留频率与信道计算，无法获得的丢包速率使用 −1 表示。 |
| `WifiAdapter`、`NetworkPxrAdapter` 及其辅助类 | 9 处 Wi-Fi 信道统计调用在系统拒绝扫描时返回空结果或失败标志，不额外申请定位权限。局域网内发现电脑仍走 NSD。 |
| `DeviceServiceNativeEventHandler.initUsbState` | 若系统暂时没有 USB 状态广播，则保留原有初始状态，避免访问空对象。 |
| `NetworkDiscoveryUtil.start`、`StreamingDeviceService.onBind` | 使用 Android NSD 注册 `_picoxrss._tcp.` 服务。保留原来的连接流程和 `com.pxr.streaming.permission.ACCESS_STREAMING` 权限检查。 |
| `s2.a.o`、`StreamingDeviceService.startNativeGameActivity` | 保留用户操作触发的 `PssAPi.startSteamVR` 调用和状态检查，记录其返回码。显式游戏 Intent 增加 `com.oculus.intent.category.VR`，沿用原 action、任务标志和显示选项。 |
| `StreamingDeviceService.startBodyCalibrateApp`、`SwiftCalibratingTipsActivity.jumpToSwiftApp` | 0.2.20 恢复原版分支：需要提示时显示互联原有确认页，其他请求直接进入追踪器。确认或直接分支均显式打开 `com.pvr.swift/.MainActivity`，传递 `enter_mode`、`enter_flag` 和 `enter_app_name`。0.2.15 恢复原包名，使用者已移除另一份旧改版。这里只完成应用间跳转逻辑，追踪器配对、标定及位姿回传需要单独验证。 |
| `lib/arm64-v8a/libstreaming_server.so` | ELF 的 `DT_NEEDED` 含 `libpico_openxr_loader.so`。在 `OpenXrProgramImpl` 的 `CreateInstanceInternal`、`InitXrProcAddress` 和 `InitializeActions` 中可见 GLES、刷新率、PICO 与 BD 扩展、三种 ByteDance 手柄路径。身体追踪还会查询 `xrGetBodyTrackerPosePICO`、`xrGetMotionTrackerModeBD` 等。Quest 的通用 OpenXR 运行时不能直接提供这些厂商接口。 |

## 串流入口的静态核对

原版 `StreamingGameActivity` 继承 Google `GameActivity`，在加载串流库前会用 `AppCompatActivity.setContentView` 安装画面。该入口沿用应用级 `Theme.PICOConnect`，避免 Android 平台全屏主题缺少 AppCompat 属性导致的启动异常。全屏行为保留原有窗口代码。成品测试检查游戏入口是否正确继承主题。

原生库通过 `xrGetInstanceProcAddr` 取得 `xrInitializeLoaderKHR` 并传入 JavaVM 和 Android 上下文。实例创建前，原库会按运行时可用性筛选 14 项扩展，但无条件申请 `XR_EXT_eye_gaze_interaction`。应用内适配器会在该扩展缺失时将其移除。原库在 `xrCreateSession` 成功后才查询体感追踪等厂商函数。查询失败会记录日志，`InitializeSession` 未用这些查询结果判断会话是否创建成功。后续手柄绑定和眼动绑定也有各自的返回值。因此仅凭会话创建成功，无法判断输入、视频解码或逐眼渲染是否可用。

## 重建 Java 适配部分

构建机使用 JDK 17、Android API 34 的 `android.jar` 和 R8 8.5.35。设置 `JAVA_HOME`、`ANDROID_JAR`、`R8_JAR`，以及可写的工具目录 `QTOOLS`。首次运行从 Maven Central 获取 dexlib2 及依赖并核对 SHA-256，可提前将同名 JAR 放入 `$QTOOLS/dexlib` 供离线构建。

```sh
python3 connect/build.py '互联_10.6.6.apk' "$QTOOLS/connectdex"
```

脚本拒绝不匹配的原始 DEX。构建后重新读取 `classes.dex` 与 `classes2.dex`，核对 7,717 个原类、30 处新增调用的目标及签名，并检查原有 SteamVR 请求调用点仍为一处。此步骤不生成已签名 APK。重新封包时保留这两份 DEX，并移除旧版 `assets/dexopt/baseline.prof` 和 `baseline.profm`。

## 连接电脑后闪退的修正与只读诊断

0.2.3 对 `w2.k.d(String,String,int,String)` 这一个无返回值的电源场景上报方法直接返回。原版在检查服务是否为空前先调用 `IPowerAdvisor$Stub.asInterface`，在 Quest 上会抛出类解析错误。构建时验证目标方法和原查找次数，成品验证两份 DEX 都没有残留依赖。保留桌面请求、SteamVR 请求、连接授权及 Android 的 WAKE_LOCK 权限。PICO 专有电源调度仍不可用。

挂载核对完成后，执行 `python3 tools/check_connect.py "$SERIAL" --seconds 120`，看到监听提示再从原应用操作。可以按 Ctrl+C 提前结束。工具只读当前用户互联独占 UID 的新增日志，输出已知事件及计数，不启动应用、不清空或保存原始日志。时间窗从设备当前时刻开始。若日志被系统过滤或应用未输出相应信息，需在原界面核实。

先确认设备列表和连接状态，再看 EGL、桌面启动返回码及异步响应。无画面时分别核对桌面 Surface、解码和实际显示。有崩溃时先区分 Java 异常与原生信号，再检查相关进程的新堆栈。桌面可操作且能重连后，继续核对 SteamVR 状态、OpenXR 会话和双目提交。每阶段都需记录用户实际看到的结果。

## 真机检查

1. 从互联主界面开始，确认能发现同一局域网的 PC，按原流程连接并确认能显示电脑桌面。不要单独启动游戏 Activity，原版会检查串流服务状态。
2. 手动选择 SteamVR。通过 `adb logcat -s Q3Connect` 查看请求返回码和游戏 Activity 启动记录。两条日志均无法证明已有视频帧。
3. 在 PC 端确认 SteamVR 识别虚拟头显且正在渲染。头显内分别检查双目连续画面、头部位姿、手柄输入与振动、音频、退出再连接。单独记录开发版和正式版追踪器的实际校准及游戏内位姿。

0.2.4 构建时还会重读导出的 DEX，校验 6 处桌面调用的目标、调用类型与返回寄存器。上层调用 `PssAPi.startDisplay`、`PssAPi.stopDisplay`，再由 `BaseHandler` 分派。原生启动走 `nativeStartDisplay`，停止走 `nativeSendJsonEvent` 的 `StopDisplayStreamingRequest`。同时确认电源上报方法只含一条返回指令。此次提高了构建检查范围，互联 APK 与最终 0.2.3 逐字节一致。


## 0.2.10 性能面板字体

Quest 没有 `/system/fonts/PICOSansSC-Regular.ttf`。原始互联 10.6.6 在 `PerformancePanelModule::Init` 先调用 `AddFontFromFileTTF`，再将 APK 的 `assets/font/fa_solid_900.ttf` 用合并模式加到图集。首次读取失败时没有可合并的主字体。实机 SIGSEGV 发生在 `ImFontAtlas::AddFont+460`，偏移 `0x5e20dc`，取空列表最后一项时崩溃。

[构建工具](../tools/connect_font.py)只在 `libstreaming_server.so` 的 `0x24c5ef` 将路径等长替换为 `/system/app/QPHConnect/PICOSansR.ttf`。原构造函数复制 32 字节后另写 `.ttf` 与结尾零，两个路径的长度和后缀相同。机器指令、代码布局、原版图标、面板 UI、视频和姿态读取逻辑未变。原字体取自本地 PICO OTA，安装、只读核验和回滚均以互联目录为单位。若只替换 APK，缺失的字体会再次触发故障。

## 1.0 的校准与姿态数据

1. 互联原生串流入口先接收电脑侧 `StartBodyTrackingCalibAppEvent`。根据会话及运行时条件，经 `VideoRenderOpenXR::StartBodyTrackingCalibApp` 和 Android 桥接到 `handleStartSwiftApp`、`startBodyCalibrateApp`。应用保留原提示及确认后打开 Q3 追踪器主入口的流程。页面由追踪器按原版隐私、引导和已选版本决定。正常开启 VR 本身不能证明电脑发出过校准请求。
2. 实时姿态是独立通路。互联请求的 `xrGetBodyTrackerConnectStatePICO`、`xrGetBodyTrackerCalibStatePICO`、`xrGetBodyTrackerPosePICO`、`xrGetMotionTrackerModeBD` 等在该 Quest 实机返回 −7（XR_ERROR_FUNCTION_UNSUPPORTED）。互联从 OpenXR 获取连接、标定和最多 24 个关节，未直接读取 Swift 内部的蓝牙接口。
3. 追踪器的 [Peripheral.imu](../swift/src/dev/qph/swift/Peripheral.java) 只对原始通知计数。早期仅有两张设备卡片和真实的通知统计。后续已核对 27 字节字段、时间和单位，详见[实测](verification.md#0216-后续互联实测)。仍未通过原厂标定和解算取得可供游戏使用的骨骼。需要验证原厂算法输入输出、跨应用数据交付和掉线失效。保留用户的现有绑定，不伪造校准状态、身体关节或厂商扩展。

### 串流统计与隐私

`tools/check_connect.py` 仅检查本次互联进程所属独占 UID 的新增事件。遇到两路同尺寸的视频统计时分别显示源帧率，并单独显示头显应用的 FPS 与目标刷新率。启用插帧时，二者可能相差一倍。AAudio 已启动、绑定成功、双目投影被接受都需另向本人核实声音、操作和画面质量。工具不保存原始日志、电脑型号、用户信息或坐标。

### 0.2.11 投影与校准观察

[互联适配器](../native/README.md#0211-双眼投影)保留视频对应的头姿和运行时视野。确认帧来自地面空间后恢复双眼。实际目视仍未通过。

`tools/check_connect.py` 分别显示原生校准回调、Q3 包可见性、原确认页进入前台、本人取消或确认、打开追踪器的调用返回及异常。原版 flag 0 对应 enter_mode 1，1 对应 2，其他值对应 0。确认后显式启动 Q3 的原 MainActivity，后续由用户已选版本和原流程决定。实机 180 秒未见本次回调。即使跳转成功，仍需通过真实校准取得身体数据。

### 0.2.12 俯仰修正

互联仅在水平视角变化时更新电脑端视野。首个有效的 VIEW 双目查询开始就要让两端使用一致的上下角。按双眼实际最大垂直半角建立对称视野，保持每眼水平角和视频原有头姿。见[实机对照](verification.md#0212-上下视角)。

### 0.2.13 串流产品名与颜色

`StreamingDeviceService.nativeInitServer` 从 `AppUtil.getProductName()` 取得用于串流的产品名。只在这条读取路径将原版产品字符串设置为 `PICO 4 Ultra`。设备列表走另一条路径，`m2.f.t()` 仍将 `Build.MODEL` 写入 `DeviceInfo.setName`，通过 `DeviceConnectionWrapper` 发送。未改系统属性、序列号、安装 ID、权限、版本或原始应用图标。原生服务日志可确认收到产品名，电脑最终用哪项选择图标须查看电脑界面。

眼画面的 [sRGB 传递](../native/README.md#0213-双眼视频颜色) 仅在原版的两个独立眼链同时绘制时生效。独立面板继续原来的写入路径。

### 0.2.14 手柄与校准跳转

互联 10.6.6 从一个动作读取手柄姿态。用[握把适配](../native/README.md#0214-touch-手柄)保留指向方向并替换位置。用 `python3 tools/check_connect.py "$SERIAL" --seconds 120` 在进入 VR 前观察左右空间、首次有效样本和回退。低于或高于只比较两个读数，不能用于判定实际虚拟手柄偏离了多少。

原版 `StreamingDeviceService.startBodyCalibrateApp` 通过 `AppUtil.isPackageExist` 调用 Android 的 `getPackageInfo`。未找到指定包会提前返回。移植版声明可见 `dev.qph.swiftapp`，检查该包，并在确认后向 `dev.qph.swiftapp/com.pvr.swift.MainActivity` 传递原有的 `enter_mode`、`enter_flag` 及 `enter_app_name`。类所在的 Java 命名空间与 APK 的安装包名可不同。原追踪器的 Game 列表仍包含 `com.picovr.picostreamassistant`。互联安装包名从未改变。删掉另一份旧改版后，Quest 仍能解析目标组件。实际跳转待 PC 校准回调与本人确认。身体姿态需另外核验 OpenXR 查询和真实设备数据。

0.2.13 的电脑实测图标和名称均为 PICO 4 Ultra，说明分别传递本机型号和串流产品名不足以独立控制这一处显示。保留 P4U 图标配 Q3 名称的目标。

### 0.2.15 原包名及 1.0 会话

原版互联包名保持不变。追踪器的查询和确认后目标均恢复为 `com.pvr.swift`，主入口为 `.MainActivity`。[DkSession](../connect/DkSession.java) 在原 VR 页面启动时请求 [DkVrService](../swift/src/dev/qph/swift/DkVrService.java)，停止时释放。两侧核对签名与消息来源。只回报连接阶段，不把切换发送模式的确认解释为校准或骨骼成功。详见[开发版](dk.md)。

### 0.2.16 低延迟与有效帧

互联与追踪器经签名权限和调用方身份核对，用消息返回两个匿名计数。第一个值为 −3 未选 1.0、−2 全局关闭、−1 蓝牙或权限不可用、0 到 2 已确认低延迟的路数。第二个值是其中最近 500 毫秒内收到有效 IMU 样本的路数。离线、失效或退出时清除旧状态。校准入口、快速传输和骨骼回传分别验证。[后续实测](verification.md#0216-后续互联实测)已看到释放、恢复档 7、再进 VR 确认档 0 和两路有效计数。档 0 仍约 10–11 次/秒，0.2.17 另加[间隔诊断](dk.md#0217-设备与回调间隔)。0.2.17 的互联只更改清单版本，原有手柄、颜色、投影和名称逻辑均保留。

### Windows 客户端的图标和名称

本人电脑互联 10.6.6 此前显示 PICO 4 Ultra 图标和同名标题。Android 的产品名和设备名有两个来源。串流库的 `ps_rpc.DeviceInfo` 有 ID、名称、系统类型和版本，未发现单独的图标字段。

[官网](https://www.picoxr.com/global/software/pico-connect)提供的 Windows **10.6.7** 安装包摘要为 `3a59bcddc1d35c4a6ba6fb3697301fe6019b255dc5c0f5cb803e8cd87ec65569`，本地只读核对 app.asar 内页面脚本，摘要为 `c987e9c54866ed7310b75c3d0a4f04fcfcce2994ea28bba67a511f9967f78c32`。该版本连接页把 `deviceName` 同时交给名称和图标。名称含 SPARROW 时标题固定为 PICO 4 Ultra，图标优先匹配包含字符 3 的 Neo 3，再判断 4 ULTRA 或 SPARROW。单独发 Q3 无法满足该页的两项要求。尚待核对 10.6.6 和其他独立别名来源。未操作本人电脑。

### 0.2.18 互联与采样诊断

互联 APK 相对 0.2.17 只提升清单版本，保留手柄、视角、本人调节的伽马和 P4U 产品名。追踪器新增[独立的三秒有效帧计数](dk.md#0218-原厂时钟与采样窗口)。两款应用间的协议仍仅包含选择及连接状态和新鲜数据路数。PC 10.6.7 连接页同时用 `deviceName` 决定图片和标题，含数字 3 优先走 Neo 3 分支，SPARROW 的标题被固定为 PICO 4 Ultra。目前尚未核对本人电脑的 10.6.6 页面，P4U 图标加 Q3 标题未通过。


### 0.2.20 原生连接状态

0.2.19 已连上两只 1.0，但 DkSession 收到 STATUS 后只记计数，未填入原互联私有 OpenXR 查询，电脑收不到原库的 UpdateBodyTrackerStateEvent。这和 PC 发出请求后 Java 是否能启动 Swift 是两个断点。用户要求保持 PICO 原生体验，因此继续使用原库通知、电脑原菜单、互联原确认页和 Swift 原页面。

0.2.20 的协议 2 增加真实 GATT 连接列表，使用已选择、仍系统绑定、实际就绪设备的稳定应用内 ID（1–31），不传蓝牙地址或序列号。单台连接也可见。列表与低延迟档位、新鲜 IMU 路数分开。没有心跳 3 秒、客户端解绑、服务死亡后清空，拒收旧绑定和错误协议。

[应用内提供者](../native/connect_body.h)实现四个已核对 ABI 的私有调用：模式配置、保存 key 与 48 字节设置、13 字节连接结构、未完成校准状态。原构造函数默认将偏移 546 设为 1，原 CreateBodyTracker 仍执行“模式 1 → 配置 → 激活”顺序；没有修改原库门槛或扩展枚举。设置当前只保存在此实例，尚未传给 DK 算法。姿态、电量和追踪器模式类型仍未提供。已连接但未校准时，原更新循环会通知电脑，然后返回 −1，不调用姿态函数。

原库还核实了会话运行与 Android bridge 的条件；查询 MotionTrackerMode 失败时仍走通用校准配置，并非直接取消跳转。该枚举不能当作 1.0/2.0 代际。另修正旧移植版一律先显示确认页的改动：原 startBodyCalibrateApp 与 jumpToSwiftTipsActivity 的分支、寄存器、常量和目标均和原 APK 对照，只有诊断调用插入；直接分支保持直接进入，确认页取消时不跳转。显式入口保留 caller 与三个 extras。原 MainActivity 按用户选择版本及 enter_mode 路由，V1 继续保留连接、固件/手柄条件和原 CalibrateManager。仅打开主入口不能证明原厂校准已出现或成功。

本地指令对照覆盖构造默认值、256 组创建参数、创建失败门槛、256 组未校准连接通知和 ID 转换、72 种校准路由。签名 APK 的 JNI 和 OpenXR 查询已在本地 Android ARM64 运行，输入为测试数组；主机测试覆盖过期与清除。电脑实际菜单、首次提示、真人佩戴校准和游戏回传尚未实测，不作为已恢复原生体验的结论。详见[本地验证](verification.md#0220-原生连接状态)。


## 0.2.21 校准头姿通道

连接状态通道保留，协议从 2 升为 3。校准时追踪器可按每帧拟合时间请求互联当前 OpenXR 会话的历史头姿，详细边界见[开发版校准](dk.md#0221-原厂校准阶段与互联头姿)。没有自行启动沉浸 Activity，未改变串流渲染、手柄、颜色和投影。两款 APK 需配套使用。

仅新增了真实头姿查询和阶段回调，**互联仍未输出身体姿态，也未宣称完成校准**。PC Dashboard 菜单、首次提示、打开原校准窗口时 XR 会话是否仍能定位、真实校准和游戏全追仍需真机逐项确认。无法取得头姿时保留缺样本/不可用结果。


## 0.2.24 各页面默认窗口与原提示适配

原版布局、清单、密度变体及桌面动态尺寸的后续直接拆包核对见[原包尺寸表](connect-window-audit.md)。其中 0.2.24 的桌面 1600×1000 是新增初始候选值，原版桌面随串流 Resolution 和工具栏动态计算，并无该固定默认值。

用户反馈连接电脑页面过大，PC 桌面、进入 VR 的手柄操作和校准确认提示过小。用户两份 Meta MHT 附件内容相同，保存了官方[创建新应用的清单要求](https://developers.meta.com/vr/documentation/android-apps/create-app#manifest-requirements)。其中明确在各 Activity 的 `<layout>` 内用 `android:defaultWidth` / `android:defaultHeight`（dp）声明可调整窗口的初始大小，示例为 1024×640。示例不是所有应用的强制尺寸。附件没有给出 dp 与物理米制大小的换算，也没有保存所链接的窗口大小详情页。

本版本在互联清单为各 2D Activity 分别设置下列初始值，不设置最小或最大值，用户仍可手动调整。这些数值由当前原布局选定，尚未在 Quest 3 确认观感。

| 页面 | Activity | 默认宽×高（dp） |
| --- | --- | --- |
| 连接电脑主页 | `ui.MainActivity` | 1200×800 |
| PC 桌面 | `ui.DesktopActivity` | 1600×1000 |
| 桌面启动中转页 | `ui.SplashActivity` | 1600×1000 |
| 手柄操作提示 | `ui.ControllerRemindActivity` | 960×720 |
| 校准确认提示 | `deviceservice.ui.activity.SwiftCalibratingTipsActivity` | 960×540 |
| 电脑串流授权提示 | `deviceservice.ui.activity.StreamAuthorityActivity` | 960×640 |

Main 原默认值引用 `dp_1536` / `dp_1280`，这些资源在默认和 xxhdpi 配置是 dp，在 560dpi 配置却是 px。本版使用清单内的明确 dp 字面量。主页内部仍是原 1120×720 卡片，桌面保留原视频比例、工具栏和接收分辨率。PICO 原系统调整窗体调用在 Quest 的型号分支不会实际执行，因此本次使用 Meta 文档的清单机制设置初始窗口。

三个提示页是独立透明 Android Activity，各有一张固定约 480dp 宽的原卡片。手柄和校准提示有一层外部容器，授权提示的根自身就是四控件卡片；适配器分别核对这两种结构。仅扩大外窗不足以扩大卡片。[PromptWindow](../connect/PromptWindow.java) 在原 `setContentView` 后为这三个页面安装布局监听，按实际内容区域扣除 16dp 边距，将原卡片等比缩放并居中。布局/附着变化后重算；零尺寸和布局结构不符时跳过，不循环请求布局。没有替换资源、文字、原按钮监听或确认/取消逻辑。Android View 的变换由原 View 层级承载，Quest 射线点击与可访问性仍需真机确认。

`StreamingGameActivity` 不声明上述 2D 默认尺寸。原生 VR 视频、颜色、伽马、双目投影及手柄适配与 0.2.23 相同。本轮继续只离线，不安装、不重开、不重启。默认值是否被当前 Horizon OS 接纳、是否沿用系统保存的旧尺寸、运行时拖动后的布局和点击、桌面工具栏及视频比例均待实测；不能用本地编译与模拟证明可见尺寸已经合适，也不能据窗口修正宣布校准和游戏全追完成。

## 0.2.25 桌面固定尺寸与动态路径复核

按用户要求补充读取原 `DesktopActivity.resizeView`、`DesktopGLSurfaceView`、`DeviceUtil`、`DesktopGLSurfaceView` 的 200dpi/560dpi 资源与 `Build.getSerial` 分支，完整公式、工具栏/状态栏、单位和设备分派见[原包尺寸表](connect-window-audit.md#2026-12-30-续查完整动态算法单位与-0225-固定尺寸)。

结论：Quest 3 的 `Build.getSerial` 适配使原 `DeviceUtil.c()` 返回 `UNSUPPORTED_DEVICE`，原 `DeviceUtil.j` 在桌面和主页的调窗请求直接返回 false；Quest 也没有 `com.picovr.systemext.interface` 的 `resize_display` Provider 或 `ScenesManager`。Horizon OS 对 2D 面板只公开清单默认尺寸和用户拖动；Meta 文档给出面板 320–1600dp 宽、500–960dp 高。因此未恢复原版运行中由应用请求的外窗调整，保留原调用链和视频分辨率尺寸，改用固件默认密度核算的固定初始外窗。

Quest 3 固件 `ro.sf.lcd_density=200`（density 1.25）。按 1920×1080 串流和原工具栏 48dp：

`外窗 = 1920px × (1080px + round(48dp × 1.25)) = 1920×1140px = 1536×912dp`

视频为 1536×864dp（16:9），工具栏 48dp，总高 912dp。0.2.25 将 `DesktopActivity` 和 `SplashActivity` 的清单尺寸改为 1536×912dp，六个 2D Activity 都设置 `android:resizeableActivity="true"`以便用户缩放时重新布局。连接页保持 1200×800dp，三张提示保持 960×720/960×540/960×640dp 和原 `PromptWindow` 缩放。没有改 `StreamingGameActivity`、串流渲染、OpenXR、原资源和胶囊/菜单。

此数值是离线核算。实际面板密度、显示大小设置、系统旧尺寸记忆、工具栏实际测量和射线/手柄点击仍需真机确认；Meta 指出面板显示密度会随设备和显示大小设置变化，若密度不是 1.25，固定 dp 外窗与按串流像素设置的视频层会出现留白或裁切。不得据此宣布窗口观感或全部功能已通过。

## 0.2.26 连接电脑主页默认外窗修正

用户报告连接电脑（配对）页仍不对。复核原版 `MainActivity.resizeWindow()`：`onResume` 每次调用 `DeviceUtil.j(activity, 1400, 900, displayId)`，传入的是 **px**，未在调用点先做 dp 换算；`MainActivity` 原清单默认仍是 `dp_1536 × dp_1280`，内部内容卡片为 `dp_1120 × dp_720`。Quest 上 `DeviceUtil.j` 的型号分支返回 false，因此原运行时缩放不会发生，0.2.24/0.2.25 的 1200×800dp 只是开发时候选值，并比原版稳态多出 80dp。

Quest 3 固件密度为 200dpi（density 1.25），原版 1400×900px 恰好等于 1120×720dp，也与原卡片尺寸一致。0.2.26 将 `MainActivity` 的清单 `<layout>` 默认尺寸改为 **1120×720dp**；页面原布局、按钮、提示流程、`PromptWindow`、桌面 1536×912dp、三张提示 960×720/960×540/960×640dp 与 `resizeableActivity=true` 均不变。没有新增或替换 PICO 系统调窗能力；Quest 仍依靠清单初始尺寸和用户手动拖动。

本轮仅离线，未安装、重开或重启头显。1120×720dp 在 Quest 3 的 200dpi 下为 1400×900px；实际面板密度、系统保存旧任务尺寸、窗口观感和射线点击仍需真机确认。若用户所见“配对页”另指追踪器内的 V1 设备配对弹窗，该弹窗由 `ConnectFragment.showPairDlg` 特判 `480×520dp`，本轮没有改追踪器 Java/资源，只改互联清单。

## 0.2.27 按头显实测调整配对页默认外窗

用户随后确认指的是前台互联配对页，并说“我已经调好大小了”。本轮按用户要求只读连接头显查看当前页，没有安装、重开或重启。

只读核对结果：前台是 `com.picovr.picostreamassistant/.ui.MainActivity`（安装版本仍为 0.2.25，`versionCode=1000606010`），窗口请求/帧为 **1423×917px**，应用配置为 `w1138dp × h734dp @ 200dpi`，`density=1.25`。换算为 dp：1423÷1.25=**1138.4dp**，917÷1.25=**733.6dp**。设备上 `ActivityWindowInfo.taskBounds` 另显示 2175×1450，但当前可见窗口和 `WindowManager` 帧均为 1423×917；默认尺寸按实际窗口帧和应用 DisplayMetrics 取值。另看到追踪器前台 `MainV1Activity` 窗口 1631×1088px，未改动。

0.2.27 把 `MainActivity` 清单 `<layout>` 默认外窗改为 **1138.4×733.6dp**（保留 0.2.26 的 1120×720dp 作为旧成品）。用户随后又要求把 PC 串流页的当前大小也写入：只读看到前台 `DesktopActivity` 窗口帧 1944×1200px，应用配置 w1555dp × h960dp、200dpi，换算为 **1555.2×960dp**；`SplashActivity` 与桌面保持同默认值。0.2.26 的 1120×720dp 来自原版 1400×900px 请求的推算；0.2.27 按用户调好的实际大小覆盖。其余连接页布局、按钮、`PromptWindow`、三张提示尺寸、重排标志和追踪器清单均不动。

本轮只读取设备，未部署 0.2.27；新安装后的默认尺寸是否复现 1423×917px、系统是否仍保留旧的任务尺寸，需要用户上机确认。

## 0.2.29 两个同时可见的窗口

按用户要求直接读取 Quest 3 上已打开的两个互联窗口。两次记录均为 200 dpi，连接电脑页 1443×922 px，PC 桌面 1935×1200 px。已在 `manifests/connect/AndroidManifest.xml` 把 `MainActivity` 默认外窗设为 1154.4×737.6 dp，`DesktopActivity` 和 `SplashActivity` 设为 1548×960 dp。保留手动缩放、原视频层、工具栏、提示尺寸及 VR 画面。见[两次采样与换算](connect-window-audit.md#0229-采用的-quest-3-双窗口实测值)。0.2.29 尚未安装，系统恢复旧窗口时可能沿用上次拖动结果。
