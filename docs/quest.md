# Quest 3 固件核查

工作区的 `q3_52433670017700520 (1).zip` 是 Quest 3（`eureka`）完整 A/B OTA。已校验 `payload_properties.txt` 的 FILE_HASH，以及 `system`、`system_ext`、`product`、`vendor`、`odm` 镜像与 payload 清单中的 SHA-256。以下结论来自此固件的静态检查，真机运行时可能因更新发生变化。

| 核查位置 | 结果与适配影响 |
| --- | --- |
| `META-INF/com/android/metadata`、`/system_ext/build.prop` | Android 14、API 34、Horizon OS 2.7.0、构建 52433670017700520。系统启用特权权限白名单检查，普通 APK 不会自动取得 PICO 系统权限。 |
| `/product/etc/permissions/android.hardware.bluetooth{,_le}.xml` | 声明传统蓝牙和 BLE。现代应用需申请附近设备权限并检查蓝牙状态。能扫描、建立 GATT 连接或 Android 配对成功，均不足以证明追踪器完成协议初始化、校准或位姿上传。 |
| `/system_ext/etc/permissions/oculus.software.vr.app.hybrid.xml` | 支持同一应用内使用 2D 界面和沉浸式 Activity，版本 2。沉浸式入口需单独声明并验证。 |
| `/odm/etc/openxr/1/active_runtime.aarch64.json` | 软链接到 `/apex/com.meta.xr/active_runtime.aarch64.json`。其 library_path 指向 APEX 内 `VrDriver.apk!/lib/arm64-v8a/libopenxr_forwardloader.so`，由系统选择运行时。 |
| `/product/app/OpenXrRuntimeBroker/OpenXrRuntimeBroker.apk` | 包含 `DisabledRuntimeBroker` 和 `DisabledRuntimeSystemBroker`，不可假定查询 provider 会返回运行时。使用支持 Android 清单回退的 Khronos loader，按 Android 规范传入 JavaVM 和 Context。 |
| `VrDriver.apk` 内的 `libvrapiimpl.so` | 可见 Touch、OpenGL ES、FB 刷新率及手部追踪相关字符串。可用扩展以真机 `xrEnumerateInstanceExtensionProperties` 和对应设备能力查询为准。未见 `XR_PICO_body_tracking` 或 `XR_BD_motion_tracking` 的实现证据。 |

系统虽含 `/system_ext/lib64/libopenxr_loader.so`，但 `/system_ext/etc/public.libraries-oculus.txt` 未将其列为公开库。应用应自带 arm64 loader，保持 Quest 系统运行时、其他游戏、手柄配对与系统配置原样。迁移时还需确认 PC 端确实产生 SteamVR 视频帧，并在 Quest 端验证双目图像、头手位姿、按键、振动、重连及持续运行。仅启动 Activity 或显示 PC 桌面无法验收 VR 串流。

## 存储权限申请

在已核对分区 SHA-256 的 Quest 3 固件中，`/system/apex/com.android.permission.apex` 的 `apex_payload.img` 包含 `/priv-app/PermissionController@UP1A.231005.007.A1/PermissionController.apk`。该 APK 的 SHA-256 为 `8f415b3e8a5cfbaf03ae5d6e8b5cb0af1f7ffb1f9082a3cbdbc929b7295d7526`。用 `aapt dump xmltree` 和 `aapt dump --values resources` 核对到以下内容。

- `com.android.permissioncontroller.permission.ui.GrantPermissionsActivity` 声明处理 `android.content.pm.action.REQUEST_PERMISSIONS`，启用开关 `config_enablePermissionController` 默认值为真。
- `/product/overlay/PermissionControllerRRO.apk` 的目标为 `PermissionControllerRoles`，用于角色配置。
- 固件中存在申请入口。系统对具体权限的处理还取决于当前登记的应用清单、SDK、授权历史和系统策略。只读工具另查当前用户的组件解析及权限登记，实际窗口以头显为准。详见[0.2.7 复测步骤](verification.md#027-存储权限和部分服务)。

## 设置地面高度

在用户的 Quest 3 OTA 中，`/system_ext/priv-app/SettingsPanelApp/SettingsPanelApp.apk` 版本 1044.0.0.94.433，版本号 675101053，SHA-256 为 `84520219f5a797acaf8e3446c814eaa39b5398472d6992c6604b7bcb115f7833`。2026-12-28 连接的 Quest 3 报告同一版本号，可解析下面的设置组件。

| 项目 | 固件依据 |
| --- | --- |
| 入口 | 导出的 `com.oculus.panelapp.settings/.SettingsActivity` 支持 `com.oculus.action.SETTINGS`。通过 `Intent.putExtra("uri", "/boundary?setting=boundary_adjust_floor")` 传字符串。 |
| 路径 | `SettingsActivity.onCreate` 和 `onNewIntent` 均交给 `A00(Intent)`，在 0x114 至 0x124 处理动作和 extra。`LX/0bL;->A00` 读取 `setting` 查询参数。`LX/0ZX;->A1S` 的路径是 `/boundary`，页面由 `LX/0aK;->A02` 解析。 |
| 条目 | 设置项 `LX/0Cu;` 对应 `FLOOR_LEVEL` 和 `boundary_adjust_floor`，独立于调整边界的条目。`LX/10I;` 构造该页。`LX/09f;` 和 `LX/0HA;` 包含设置搜索链接的拼接逻辑。混淆类名和偏移仅适用于这份固件。 |

从固件的 system_ext、product、XR APEX 及部分 system 目录取出 109 份应用清单，按地面、地面高度和边界调整相关英文名称核查。发现 VrShell 的通用 `GUARDIAN_ADJUST_SETUP`，未找到另一个明确公开的仅调地面动作。这项检索不排除其他系统版有不同入口。没有调用 Guardian 私有服务，也不替用户修改边界。地面设置项请求由[两处原按钮](../swift/src/dev/qph/swift/Platform.java)发起。系统拒绝或组件不存在时退回 VrShell 设置，仍不可用则提示手动检查。

可只读核对当前用户的处理组件。此查询不启动设置，也不能证明页面已滚动到目标条目。

```sh
adb -s "$SERIAL" shell cmd package resolve-activity --brief --user current -a com.oculus.action.SETTINGS -p com.oculus.panelapp.settings
```

`VrDriver.apk` 内 `libvrapiimpl.so` 含有 `XR_MND_headless`、`XR_EXT_local_floor` 和 `xrConvertTimespecTimeToTimeKHR` 的名称。运行时面向应用的扩展枚举、创建会话是否获准、能否定位及原版预览是否实际消费要分别测。打开设置并不会把地面值作为返回参数传给应用。

## 0.2.16 的用户区安装与运行库

两款测试版已通过 Android 更新。用 `python3 tools/check_quest.py "$SERIAL" --installed --verify dist/QPH-Quest3-0.2.16-experimental.zip` 核对活动 APK、字体与入口。只观察追踪器用 `python3 tools/check_quest.py "$SERIAL" --installed --verify dist/QPH-Quest3-0.2.16-experimental.zip --xr-seconds 120`。两项命令都不启动应用。无 `--installed` 的核对仍要求目标系统路径，不能把用户区安装记为模块生效。见[回连实测](verification.md#0216-断电回连)。

所用 Quest OTA 的 vendor 镜像 SHA-256 为 `04247d0fb2abddfd10bccaf63c281395ef38f2056d305aca6248396b55727056`。公开库名单包含 `libOpenCL.so`、`libadsprpc.so` 与 `libcdsprpc.so`。实机普通 shell 临时 ARM64 测试调用 OpenCL 枚举出一个平台、一个 GPU，返回值均为 0。仅说明该独立进程的运行条件。应用内库命名空间、原厂模型要求的运行时和实际推理还须各自验证。测试临时文件已清理。

## 0.2.17 本地包与下次上机

0.2.17 尚未上机。两款活动 APK 仍以上次 0.2.16 的结果为准。仅在获准且设备可用时核对型号、电量、两包、字体、实际安装位置和可回退版本。不得由测试程序自动确认权限、配对或修改地面。详见[验证顺序](verification.md#0217-离线验证)。

## 0.2.18 离线候选

仍保留头显的 0.2.16 与已有系统配对，未安装 0.2.18。新版本增加诊断，单独的 `dk-test/` 不会自动运行。后续需逐项确认蓝牙回调间隔、是否有真实的电脑全追请求及用户看到的原版校准页面。见[记录和顺序](verification.md#0218-离线验证)。
