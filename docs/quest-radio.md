# Quest 3 的内置 nRF 和配对接口

**这份 Quest 3 固件为 SyncBoss 指定了 Nordic nRF52833。** 目前没有证据表明它提供应用可调用、可收发 PICO 追踪器专用无线帧的通用接口。即便追踪器也使用 Nordic 芯片，频段与芯片相近仍不足以证明两端配对流程、时序和数据格式兼容。

证据来自工作区 `q3_52433670017700520 (1).zip`。除 [Quest 固件核查](quest.md) 的五个分区，还按 OTA 清单校验了 `vendor_boot`、`dtbo`、`odm_dlkm` 和 `vendor_dlkm` 分区的 SHA-256。

| 层级 | 静态检查结果 |
| --- | --- |
| 设备树 | `vendor_boot` 中 `/soc/spi@a88000/syncboss_nrf@0` 状态为 `okay`，兼容项为 `meta,syncboss-spi`，子节点 `swd@0` 指定 `meta,swd-flavor = "nrf52833"` 和 `meta,fw-path = "syncboss.bin"`。检查了 13 个 DTBO，未发现覆盖芯片型号的属性。 |
| 驱动 | `odm_dlkm/lib/modules` 含 `syncboss_spi.ko`、`syncboss_miscfifo.ko`、`syncboss_timesync.ko`、`syncboss_powerstate.ko`、`syncboss_direct_channel.ko`。与内核的 SPI 通道连接的是运行既定固件的微控制器。 |
| 无线固件 | `/odm/firmware/syncboss-app.bin` 包含 `Pulsar Host`、`pulsar_dm_host.c`、`pulsar_cl_host.c` 等主机端连接管理标识。Android 蓝牙则经 `/vendor/bin/hw/android.hardware.bluetooth@1.1-service-qti`，BLE 扫描结果不能证明 Pulsar 端配对。 |
| 传感器服务 | `/odm/etc/init/vendor.oculus.hardware.sensors@1.0-service.rc` 注册 `IControllerProvider` 等接口。对应服务依赖 `libsyncbossmanager.so` 和 `libsyncboss.so`。管理库导入 `syncboss_input_pair`，服务导入 `syncboss_input_enumerate_advertising_devices`。 |
| 能力边界 | `/odm/lib64/libsyncboss.so` 可见 `syncboss_internal_pulsar_read/write`、设备类型检查、配对和射频测试相关符号。已连接 Pulsar 设备读写或工厂测试接口不能视作面向第三方协议的通用无线数据接口。 |

以上检查没有实际启动配对、探测无线电或改写设备。要验收 PICO 第二代配对，仍需确认有兼容传输通道，观察真实设备完成协议连接、左右脚识别、持续数据、断电重连和校准。应用层 OpenXR 映射负责向游戏呈现已获得的位姿，无法替代接收端。当前适配器未改动 SyncBoss、蓝牙栈、Touch 配对或固件。

## 2026-12-27 真机测试

上面的表格记录固件静态检查。本次另在同构建的 Quest 3 上实际检查了控制器发现。用户同意短时中断 Touch，两次测试均使用系统的控制器管理会话。设备树显示 nRF52833，系统记录了 Pulsar 发现和恢复事件。仅记录候选数量，没有请求绑定、解除绑定或固件更新。临时检查程序已从头显移除，模块不包含该程序。

| 条件 | 结果 |
| --- | --- |
| 第一轮，最初确认配对后对话出现中断，灯态未能复核 | 12 次查询，均无候选 |
| 第二轮，用户确认正式版已重新进入配对模式 | 12 次查询，均无候选 |
| 每轮结束 | 管理会话释放，左右两个 Touch 均显示已连接。配对数仍为 2 |

固件日志的发现开始和结束事件各 24 次，未发现原系统能识别的候选。此结果只针对该构建、现场条件及当前系统接收路径。它无法证明追踪器没有发射无线信号，也不能证明硬件在其他固件下的行为。正式版仍无法在原生界面完成配对，参见[正式版传输分析](v2.md)。开发者版走另一条蓝牙路径。

## 两份 OTA 与双机对照

`python3 tools/check_v2_radio.py` 只读本地两份固定 OTA，依赖 `debugfs`、`aarch64-linux-gnu-nm` 与[固件提取工具](build.md)。脚本校验 Quest 的 odm 和 system_ext 分区，提取并核对七个文件。实机 `tools/check_v2.py` 也逐项匹配这七个摘要。包括两个 HIDL 库、传感器服务、两个 SyncBoss 库、固件和 HIDL 包装库。

两个控制器 HIDL 库的 14 类队列相同，包含 IMU、状态、按键、HID 和姿态等。管理接口列出进入和退出管理会话、发现、配对、解绑及升级。发现返回 `AdvertisingControllerInfo`，配对和启用流均需要 `ControllerAddr`。这些流未证明可用于接收 PICO Station 广播。

Neo3 实机与 Sparrow OTA 的 `libtrackerclient.pxr.so` 和 `libtrackingclient.pxr.so` 版本不同，抽查的 11 和 8 个接口均在，涵盖发现、连接、校准、电量、IMU 及骨骼读取。脚本仅比较 OTA，Quest 所检查的导出中没有找到这 19 个同名接口。结论限于这些文件及该版本，不能外推为硬件不可能兼容。
