# 互联原版 APK 的窗口尺寸核对

2026-12-30，初次核对仅离线拆包。直接读取用户提供的 `互联_10.6.6.apk`，SHA-256 为 `8b4d9b26504d7f7fe29ced3617d4a123ee268a3e89262ee8f4ff4ea94701fb29`。初次拆包未连接头显。后续在头显上测得的两个窗口见下方 0.2.29 表格。

下表区分原页面内容、Android 清单外窗以及 0.2.24 新配置。资源数值先按默认配置列出；密度变体见下表。0.2.24 的数值是开发时选的候选值，不是从原包读出的推荐尺寸。

| 页面 | 原布局和内部内容 | 原清单默认外窗 | 0.2.24 默认外窗（dp） |
| --- | --- | --- | --- |
| 连接电脑主页 | `activity_main` / `res/R5.xml`；根铺满外窗，内部卡片 `dp_1120 × dp_720`，默认为 1120×720dp | `dp_1536 × dp_1280`，默认为 1536×1280dp | 1200×800 |
| PC 桌面 | `activity_desktop` / `res/I0.xml`；根为 wrap_content。XML 初始视频高度 `dp_864`，工具栏 `dp_48`；运行后按传入分辨率重新设置宽高 | 没有声明固定默认宽高 | 1600×1000 |
| 手柄操作提示 | `activity_controller_remind` / `res/LJ.xml`；外层铺满，内部宽 `dp_480`、高度 wrap_content，图片高 `dp_360` | 没有声明固定默认宽高 | 960×720 |
| 校准确认提示 | `activity_swift_calibrating_tips` / `res/dK.xml`；外层铺满，内部宽 `dp__480`、高直接 198dp | 没有声明固定默认宽高 | 960×540 |
| 电脑串流授权提示 | `activity_stream_authority` / `res/AT.xml`；根自身就是宽 `dp__480`、高直接 198dp 的卡片，没有上面两种的外层包装 | 没有声明固定默认宽高 | 960×640 |

手柄提示的总高度会随图片、文字行数和按钮测量变化，原包没有一个可以直接写成固定数字的卡片总高度。校准确认提示指互联的确认页，不是追踪器应用内部的真人校准面板。

## 0.2.29 采用的 Quest 3 双窗口实测值

2026-12-30 12:25:34 和 12:25:40 UTC，头显上的互联版本号为 `1000606013`（对应 0.2.28）。两次只读查看 WindowManager 时两个窗口都在屏幕上，均有可显示的 Surface，`isOnScreen`、`isVisible` 均为 true。两次的窗口请求尺寸、实际帧和应用边界一致。只读测量期间未切页、调窗、安装或重启。

| 窗口 | 实测宽×高 | 系统取整配置 | 清单默认宽×高 |
| --- | --- | --- | --- |
| 连接电脑 `MainActivity` | 1443×922 px | w1154dp h738dp | **1154.4×737.6 dp** |
| PC 桌面 `DesktopActivity` | 1935×1200 px | w1548dp h960dp | **1548×960 dp** |

两个窗口均为 200 dpi，每 dp 对应 1.25 px。以像素帧除以 1.25，保留连接页小数。中转页 `SplashActivity` 沿用 PC 桌面尺寸，未单独测量。此前 1423×917 和 1944×1200 px 是上次手调记录，仅用作历史对照。此次外窗数值不改变视频分辨率、原工具栏、提示卡片和 VR 画面。系统可能恢复上次拖动的大小，0.2.29 新建窗口实际效果仍待验证。

## 实际资源单位

资源名里的 dp 不足以证明每个配置都以 dp 存储。直接解码 `resources.arsc` 的 dimension 类型和值，结果如下。560dpi 是资源限定配置，并不表示已知 Quest 当前窗口使用该配置。

| 资源 | ID | default | xxhdpi | 560dpi |
| --- | --- | --- | --- | --- |
| `dp_1536` | `0x7f0700a0` | 1536dp | 1536dp | 1536px |
| `dp_1280` | `0x7f07009b` | 1280dp | 1280dp | 1280px |
| `dp_1120` | `0x7f070097` | 1120dp | 1120dp | 1120px |
| `dp_720` | `0x7f0700e2` | 720dp | 720dp | 720px |
| `dp_480` | `0x7f0700d6` | 480dp | 480dp | 480px |
| `dp_360` | `0x7f0700c8` | 360dp | 360dp | 360px |
| `dp_48` | `0x7f0700d5` | 48dp | 48dp | 48px |
| `dp_864` | `0x7f0700e6` | 864dp | 864dp | 864px |
| `dp__480` | `0x7f070154` | 480dp | 无独立定义，使用匹配资源回退 | 无独立定义，使用匹配资源回退 |

`dp__480` 是两个下划线，与 `dp_480` 是不同资源。两个确认卡片的直接高度值为 `0x0000c601`，解码为 198dp。不能把 560dpi 的 px 变体套用到它们。

## 桌面运行时大小

原 `DesktopActivity.initSurfaceView()` 从 `PssDisplay.k().getResolution()` 取得宽高，送入 `resizeView(int,int)`；收到 `handleResizeWindowEvent` 的新 Resolution 后也再次调用。`DesktopGLSurfaceView.j(w,h)` 将这两个整数直接写到 View 的像素宽高。

`resizeView` 还为桌面总窗口记录视频高度加工具栏实际像素高度；工具栏尚未测量时，回退为 `round(48 × density)` 像素。宽不足 640 时另有按 density 转换的最小宽分支。随后通过原 `DeviceUtil.j` 请求 PICO 系统调整外窗，`forceResizeDisplay()` 会重发已记录的尺寸。

因此原包中没有可以照搬的桌面 1600×1000 固定默认值，XML 的初始视频高度也不能当作运行后的完整外窗高度。0.2.24 的 1600×1000 是新增的固定初始候选值，尚未移植 PICO 的动态外窗调整能力。

MainActivity 还在 `onResume()` 的 `resizeWindow()` 中请求整数 1400×900，经 `DeviceUtil.j` 交给 PICO provider 或 ScenesManager；这与清单初始尺寸和内部卡片尺寸是三层不同数据。原调用点没有把 1400/900 先作 dp 转换，不能把这两个整数直接宣称为 Meta 的 1400×900dp 默认值。

原手柄提示的已检查启动入口只创建普通 Intent 并加新任务标志；校准提示入口设置原组件、新任务标志和 enter_mode，没有附加宽高、米制尺寸、距离或 ActivityOptions。这两种提示 Activity 本身只设置透明背景与原布局，没有 Window.setLayout。清单的 near/far 是原 PICO 位置提示，不是原 APK 内可直接换算的观看距离。

## 对当前适配的结论

0.2.24 的连接页候选值考虑了原 1120×720 卡片及边距，提示适配器保留原卡片并等比缩放。但所有新增默认外窗数值仍需区分为适配方案，而不是原 APK 的外窗标准。桌面应继续按照真实串流比例和工具栏校核；仅查出原资源不能确定 Horizon OS 的实际物理窗口大小、系统保存的旧任务尺寸或射线点击效果。

## 离线证据与复核

本轮从原 APK 重新提取二进制清单、resources.arsc、classes.dex 和五个布局 XML，未以改包清单代替原件。`aapt dump xmltree` 核对布局和清单，`aapt dump --values resources` / dimension 解码核对资源值，dexlib2 从原 classes.dex 读取相关方法。原始输出保存在 `/tmp/qph/yd9bd/window-audit/`：

- `extracted/`：直接提取的上述原文件，仅作本地审计，不随源码分发。
- `manifest-original.txt` / `stock-manifest.txt`：原版二进制清单。
- `main-xmltree.txt`、`desktop-xmltree.txt`、`controller-xmltree.txt`、`swift-tips-xmltree.txt`、`authority-xmltree.txt`：五份原布局。
- `resources-original.txt`、`resources-original-values.txt`、`dimensions-resolved.txt`、`dimensions.json`：资源表与单位解析。
- `dex-original.txt`：从原 APK 新读取的相关 DEX 方法；`code/dex-flow-original.txt` 直接重新读取原 classes.dex，另核对 Main 的 1400/900、桌面初始化/更新/强制调整链路，以及两个提示启动入口。

此轮为只读审计和文档更新，不新增或覆盖已发布的 0.2.24 安装包，无需重新运行未修改代码的整包回归。

## 2026-12-30 续查：完整动态算法、单位与 0.2.25 固定尺寸

本节在上一轮拆包结果之上补齐 `DesktopActivity.resizeView` 的完整公式、去向、状态栏/工具栏、密度单位和 Quest 端实际执行结果。仍只读取原 `互联_10.6.6.apk` 和 Quest 3 固件，未连接或改动头显。

### 桌面动态调窗的完整代码路径

以下指令来自原 APK 的 `classes.dex`，不是改包后的代码：

```text
DesktopActivity.initSurfaceView()
  PssDisplay.k().getResolution() 得到 (width, height)
  resizeView((int)width, (int)height)

DesktopActivity.handleResizeWindowEvent()
  收到新的 Resolution 后，在 UI 线程再次 resizeView((int)width, (int)height)

DesktopActivity.resizeView(videoW, videoH)
  DesktopGLSurfaceView.j(videoW, videoH)
    -> 直接设置视频 View 的 LayoutParams.width = videoW, height = videoH（px）
  if (videoW < 640)
    windowWidth = (int)(density * max(videoW, 640) + 0.5f)   // 最小宽度按 640dp 转 px
    rendererValue = 0.0f
  else
    windowWidth = videoW
    rendererValue = 30.0f
  desktopStreaming.layoutParams.width = windowWidth
  toolbarHeight = desktopToolbarCl.getHeight()
  if (toolbarHeight == 0)
    toolbarHeight = (int)(density * 48.0f + 0.5f)             // 未测量时回退 48dp
  windowHeight = videoH + toolbarHeight
  若 (windowWidth, windowHeight) 与已缓存值不同：
    缓存这两个值
    displayId = activity.getWindow().getWindowManager().getDefaultDisplay().getDisplayId()
    DeviceUtil.j(context, windowWidth, windowHeight, displayId)
```

`DesktopGLSurfaceView.w(float)` 只是把 0 或 30 交给渲染器的一个 uniform，不参与宽高计算；上面的 640 分支是“欠 640px 时窗口最小宽度取 640dp”，不是把普通分辨率先做 dp 换算。`resizeView` 不会再加状态栏高度。

`forceResizeDisplay()` 在单双屏模式允许时，用缓存的上次 `windowWidth`/`windowHeight` 再调用一次 `DeviceUtil.j`；`windowWidth` 或 `windowHeight` 尚未记录时返回。它不重新测量分辨率。

对照当前 Quest 源码：视频层仍调用原 `DesktopGLSurfaceView.j(w,h)`，收到原 `Resolution` 的整数像素宽高；工具栏仍用原 XML 的 `dp_48`（Quest 200dpi 下 48dp=60px），尚未测量时用同一 48dp 回退；桌面内容容器宽度由 `resizeView` 设为 `windowWidth` px；**外窗**没有 Quest 端对应调用，只有清单的 `<layout>` 初始 dp 尺寸和用户手动调整。`DeviceUtil.j` 正常执行到型号分支后，Quest 的 `DeviceUtil.c()` 因 `Build.getSerial` 被适配成 `noPicoSerial()=null` 而返回 `UNSUPPORTED_DEVICE`，`j` 直接返回 false，不会调用 PICO provider 或 `ScenesManager`。

### 原系统调窗去向和 Quest 差异

原 `DeviceUtil.j(context,w,h,displayId)` 按 `DeviceUtil.c()` 的型号结果分派：

| 型号枚举 | 去向 | 参数 |
| --- | --- | --- |
| `PICO4_SERIES` / `PICO4_PRO_SERIES` | `DeviceUtil.k`：`ContentResolver.call` | `content://com.picovr.systemext.interface`，方法 `resize_display`，Bundle 键 `width`、`height`、`displayId` |
| `PICO4S_SERIES` | `DeviceUtil.l`：反射 `com.pico.api.app.ScenesManager` | `getScenesManager` / `getInstance` 后调用 `resizeAppDisplay(context,w,h)` |
| `NEO3_SERIES` / `UNSUPPORTED_DEVICE` | 不请求 | 返回 false |

Quest 没有这个 PICO ContentProvider、`ScenesManager` 或同等的应用可调用系统调窗接口。Meta 的 2D 面板文档只给出 `android:resizeableActivity`、`<layout android:defaultWidth/defaultHeight>`（dp）和用户手动拖动调整，并给出面板范围 320–1600dp 宽、500–960dp 高；没有提供应用在运行中按像素请求系统改外窗的公开接口。因此本版不能“正确恢复原版动态调窗”，继续保留原动态代码但在 Quest 上不生效，按用户要求改用计算后的固定初始尺寸，并保留用户手动缩放（`resizeableActivity=true` 使缩放重新布局）。

`DeviceUtil.k`/`l` 的调用点没有把宽度/高度再写进进程内窗口；它们只在 PICO 系统 `resize_display`/`resizeAppDisplay` 可用时改变 PICO 系统外窗。Quest 上修改这些代码不会凭空获得系统能力。没有把成功调用伪装成已完成，也没有新增系统服务、Provider 或私有 binder。

### 工具栏、状态栏和高度

- 原 APK 的全部相关代码中只有 `desktopToolbarCl.getHeight()` 和 48dp 回退；全文没有 `getStatusBarHeight` 或状态栏高度常量。`n2.y0.e(activity)` 返回的是 `Display.getDisplayId()`，不是状态栏高度。
- 主页面和桌面 XML 没有把标题栏/状态栏计入高度；三个提示 Activity 在清单中声明 `pico.vr.theme=NoCaptionBar`。PICO 系统 caption bar 或 Quest 面板的控制条由系统绘制，不在 APK 的 `resizeView` 公式内。
- Quest 2D 面板的 Control Bar 由 Horizon OS 在面板下缘悬浮显示，Meta 文档要求应用不要自己绘制标题栏或关闭按钮。因此不能把系统控制条塞进应用外窗的固定高度，也没有可在 APK 内读取的状态栏高度项。

### 密度单位与 560dpi 换算

原 APK 的 `w2.f.e(Context,F)` 实现是 `(int)(density * value + 0.5f)`，即四舍五入的 dp→px。`density = densityDpi / 160`。默认/xxhdpi 资源表中 `dp_48`、`dp_864` 等属于 dimension 的 dp 类型；560dpi 限定配置把同名资源直接存成同数值的 px。逐项解码见上面的资源表。

因此 560dpi（density=3.5）时有两个不同来源：

- XML 已测量的工具栏高度来自 `dp_48` 的 560dpi 变体，是 48px；没有经过 `w2.f.e`。
- 工具栏尚未测量时的代码回退值是 `(int)(48 × 3.5 + 0.5)` = 168px。

这会导致 560dpi 下“首次尚未测量”和“测量后”的窗口高度不同。若 1920×1080 串流在该配置运行：视频仍为 1920×1080px，窗口为 1920×(1080+48)=1920×1128px（测量后）或 1920×(1080+168)=1920×1248px（回退），换算为 dp 约为 548.57×322.29dp 或 548.57×356.57dp。`dp__480` 没有 560dpi 独立定义，回退为 480dp，而不是 480px。Quest 3 的 `system.img` `build.prop` 中 `ro.sf.lcd_density=200`，即 density=1.25，默认窗口配置不是 560dpi；560dpi 仅作为原包的单位核对，不能直接套用到 Quest。

### 0.2.25 的固定尺寸核算

Quest 3 固件默认密度为 200dpi（density=1.25 px/dp）。用户 PC 屏幕为 1920×1080：

- 视频层：1920×1080px = 1536×864dp，保持原 16:9。
- 工具栏：原 XML 48dp，在 200dpi 下为 60px = 48dp。
- 原公式的外窗：1920×(1080+60)=1920×1140px = **1536×912dp**。
- 校验：1536×912dp 在 Meta 面板范围 320–1600dp × 500–960dp 内；0.2.24 的 1600×1000dp 高度超过面板最大 960dp，且 0.2.24 桌面固定值与视频真实像素无对应关系。

0.2.25 将 `DesktopActivity`、`SplashActivity` 的 `<layout>` 改为 `1536dp × 912dp`，并为六个 2D Activity 声明 `android:resizeableActivity="true"`，使 Horizon OS 在用户拖拽时重新布局而不是缩放。连接页保留 0.2.24 的 1200×800dp，三种提示保留 960×720/960×540/960×640dp（提示的 `PromptWindow` 适配未改）。原 Main 的运行时请求是 1400×900px（200dpi 下为 1120×720dp），该请求在 Quest 上仍不会执行；0.2.24 的 1200×800dp 是保留候选，本轮没有头显新反馈，不据未实测的观感再改。`StreamingGameActivity` 不加 2D 默认尺寸。

### 离线与头显的边界

上述 1536×912dp 是基于原 APK 公式和 Quest 3 固件 `ro.sf.lcd_density=200` 的离线核算。尚未在头显核实实际面板是否采用同一密度、用户显示大小设置是否改变 `DisplayMetrics.density`、系统是否保存旧任务尺寸、拖动后控制条/射线点击是否正常。Meta 文档还说明面板显示密度会随设备和显示大小设置变化；若实际密度不是 1.25，1536dp 面板的像素宽度会按比例变化，而视频 View 仍按串流像素宽高设置，实际画面可能留白或被裁切。不能只凭离线计算宣称视觉合适或点击通过。

### 0.2.26 连接电脑（配对）主页外窗

用户报告“配对页还是不对”后，复核原 `MainActivity.resizeWindow()`：`onResume` 调用 `DeviceUtil.j(activity, 1400, 900, displayId)`，参数是 **px**，调用点没有 dp 换算；`MainActivity` 原清单默认是 `dp_1536 × dp_1280`，内部内容卡片是 `dp_1120 × dp_720`。Quest 端 `DeviceUtil.j` 在 `UNSUPPORTED_DEVICE` 分支返回 false，所以原运行时请求不生效；0.2.24/0.2.25 的 1200×800dp 是新增候选，比原卡片/稳态大 80dp。

Quest 3 固件默认密度 200dpi（density=1.25）：1400×900px ÷ 1.25 = **1120×720dp**，与内容卡片完全一致。0.2.26 将 `MainActivity` 清单 `<layout>` 默认外窗改为 1120×720dp。连接页其余内部布局、按钮、提示缩放、桌面 1536×912dp、三种提示尺寸和六个 `resizeableActivity=true` 保持不变。

补充核对：如果“配对页”指追踪器 V1 的设备配对弹窗（`ConnectFragment.showPairDlg` 特判 `dialog_tracker_list`），该弹窗当前窗口尺寸由原 APK 的 `size_480` / `size_520` 资源设为 **480×520dp**（200dpi 下为 600×650px），不是 Activity 清单默认值。本轮只按上下文把“连接电脑配对主页”改为 1120×720dp；追踪器弹窗本轮未改，需用户确认目标页后再处理。

### 0.2.27 头显实测后的配对页默认值

用户确认“我说的是那个”即前台互联配对页，并称已调好大小。只读查看设备时，前台是 `com.picovr.picostreamassistant/.ui.MainActivity`，窗口请求/帧为 1423×917px，DisplayMetrics 为 200dpi（1.25），应用配置为 w1138dp × h734dp。换算：1423/1.25=1138.4dp，917/1.25=733.6dp。`ActivityWindowInfo.taskBounds` 显示 2175×1450，和实际 `Window` 帧不一致；本轮以实际窗口帧与应用配置为准。当前安装仍是 0.2.25（versionCode 1000606010），本轮未安装 0.2.26 或 0.2.27。

0.2.27 的 `MainActivity` 清单默认外窗为 **1138.4dp × 733.6dp**（aapt2 会量化到 1/128dp）。这个值是用户实际调整后的桌面/头显窗口大小，不是原版推算值；0.2.26 的 1120×720dp 保留供对照。用户随后要求同样记录 PC 串流页当前大小：只读看到 `DesktopActivity` 窗口帧 **1944×1200px**，应用配置 w1555dp × h960dp、200dpi（1.25），换算 **1555.2×960dp**（1.25 下 1944×1200px，正好达到 Meta 面板 960dp 高度上限）；`SplashActivity` 也设为相同值。原版 1920×1080+48dp 工具栏推算的 1536×912dp 保留为历史核算。原版公式和提示缩放均未变。
