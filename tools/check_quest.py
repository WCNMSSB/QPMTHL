"""Read-only inventory of a selected Quest. Optionally verify both active APK mounts."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import zipfile

if __package__:
    from .check_connect import observe
    from .connect_font import FONT_ENTRY, FONT_SHA, PANEL_PATH
    from .check_v2 import battery_status
else:
    from check_connect import observe
    from connect_font import FONT_ENTRY, FONT_SHA, PANEL_PATH
    from check_v2 import battery_status

ROOT = Path(__file__).resolve().parents[1]
DK_ROOT = "/system/app/QPHTracker/dk/"
DEFAULT = ROOT / "dist/QPH-Quest3-0.2.33-experimental.zip"
APPS = {
    "com.picovr.picostreamassistant": ("QPHConnect", ".ui.MainActivity"),
    "com.pvr.swift": ("QPHTracker", "com.pvr.swift.MainActivity"),
}
PERMISSION_UI = "com.android.permissioncontroller/.permission.ui.GrantPermissionsActivity"
TRACKER = "com.pvr.swift"
CALIBRATION = TRACKER + "/dev.qph.swift.CalibrationActivity"
SETTINGS = "com.oculus.panelapp.settings"
SETTINGS_UI = (SETTINGS + "/.SettingsActivity", SETTINGS + "/" + SETTINGS + ".SettingsActivity")
FLOOR_QUERY = "cmd package resolve-activity --brief --user current -a com.oculus.action.SETTINGS -p " + SETTINGS
XR_EVENTS = {
    "QPH-Cal": {
        "window_head_opened 0": "1.0 普通窗口已建立定位会话，头姿待核对",
        "window_head_closed 0": "1.0 普通窗口定位会话结束",
        "window_head_unavailable": "1.0 普通窗口定位不可用",
        "request": "已请求内部校准页面", "launch_failed": "无法启动内部校准页面",
        "activity": "已创建内部校准页面", "device_check_failed": "原版设备检查未通过",
        "passthrough_frame 0": "首次聚焦透视帧已接受", "stock_panel": "已进入原版校准面板",
        "front_frame 0": "前方面板帧已接受", "foot_frame 0": "地面面板帧已接受",
        "passthrough_unavailable 0": "透视或图层能力不足", "passthrough_lost 0": "透视中断",
        "upload_failed -1": "面板上传失败", "session_aborted -1": "校准显示会话中止",
        "session_complete 0": "校准显示会话结束，校准结果待确认", "timeout 0": "等候显示或定位超时",
        "closed": "内部校准页面结束",
    },
    "QPH-Preview": {
        "floor_item_requested": "已请求系统地面设置项", "floor_item_unavailable": "地面设置项请求失败",
        "floor_settings_requested": "已退回系统设置", "floor_ui_unavailable": "系统设置请求失败",
        "headless 0": "已创建无画面会话", "head_floor 0": "已采到地面和头显",
        "grips 0": "已采到双手抓握位姿", "floor_read 0": "预览接口已返回地面高度",
        "head_read 0": "预览接口已返回头显位姿", "grips_read 0": "预览接口已返回双手位姿",
        "sampling_failed -1": "窗口采样失败", "closed 0": "窗口采样结束",
        "unavailable": "预览适配不可用", "runtime_failed": "窗口运行时调用失败",
    },
}


def xr_event(tag, message):
    """Only known milestones. Never echo raw values, exception details or device data."""
    if tag == "QPH-Swift":
        m = re.fullmatch(r"DK input gate samples=([012]) fast=([012]) factory=([012]) home=([12])", message)
        if m and int(m[3]) <= int(m[1]) <= int(m[2]):
            return f"1.0 校准检查，收到新帧 {m[1]} 路，低延迟 {m[2]} 路，可用出厂参数 {m[3]} 份，当前主页 {m[4]}.0"
        m = re.fullmatch(r"DK input unavailable operation=(thread|launch|streams|header|initialize|height|"
                         r"wait|body|stage|head|frame|release|exit) reason=(runtime|io|interrupted|protocol|linkage) "
                         r"exit=(none|running|[0-9]{1,3}) deadline=(true|false)", message)
        if m and (not m[3].isdigit() or int(m[3]) <= 255):
            return f"1.0 输入进程失败，阶段 {m[1]}，类别 {m[2]}，退出状态 {m[3]}，超时 {m[4]}"
        m = re.fullmatch(r"DK preparation timeout stage=(idle|queued|launch|streams|header|initialize|height|ready)", message)
        if m:
            return f"1.0 校准准备超时，阶段 {m[1]}"
        m = re.fullmatch(r"DK calibrated, slot roles=(7/8|8/7)", message)
        if m:
            order = "左脚、右脚" if m[1]=="7/8" else "右脚、左脚"
            return f"1.0 原厂校准通过，两路依次为{order}，实际佩戴方向待核对"
        m = re.fullmatch(r"DK body solved=([0-9]{1,9}) unavailable=([0-9]{1,9}) expired=([0-9]{1,9}) "
                         r"busy=([0-9]{1,9}) observations=([0-9]{1,9})", message)
        if m:
            solved, missing, expired, busy, observed = map(int,m.groups())
            if expired>missing:
                return
            return (f"1.0 解算有效 {solved} 帧，不可用 {missing} 帧（其中过期 {expired}），"
                    f"忙或间隔过短跳过 {busy} 组，额外头手观测 {observed} 次。互联读取待核对")
        m = re.fullmatch(r"DK input acceptedA=([0-9]{1,9}) acceptedB=([0-9]{1,9}) skipped=([0-9]{1,9})", message)
        if m:
            a,b,skipped = map(int,m.groups())
            return (f"1.0 原厂输入本次计数 A {a}、B {b}，丢弃 {skipped}。未验证校准或身体姿态")
        return {"DK standing preparation requested": "1.0 已点击开始，正在检查两路数据与头姿",
                "DK standing start unavailable": "1.0 无法开始站立校准",
                "DK background service unavailable": "1.0 后台回连服务启动受限",
                "DK foreground notification unavailable": "1.0 回连通知或前台服务不可用",
                "DK factory block SW097 optional": "1.0 设备信息和出厂参数校验通过，SW097 第三组留空",
                "DK calibration rejected factory": "1.0 出厂参数异常，未开始校准",
                "DK short press highlighted": "1.0 短按已触发对应卡片的高亮动画，实际显示待核对",
                "DK short press offscreen": "1.0 已收到短按，未找到可见卡片",
                "DK idle links held": "1.0 暂时保留空闲蓝牙连接",
                "DK factory block finite": "1.0 出厂参数含 36 个有限值，未验证佩戴校准",
                "DK factory block unusable": "1.0 出厂参数为空或数值异常",
                "DK input ready": "1.0 原厂输入进程已初始化并接收两台出厂参数，佩戴校准待完成",
                "DK input released": "1.0 原厂输入进程已按序重置两路并正常释放",
                "DK input unavailable": "1.0 原厂输入进程不可用，原因待核对，蓝牙连接另验",
                "DK GATT ready": "1.0 已完成蓝牙握手",
                "DK GATT disconnected": "1.0 蓝牙连接已关闭"}.get(message)
    if tag == "QphDk":
        m = re.fullmatch(r"session=([1-9][0-9]{0,8}) button (subscribed|write timeout|subscription unavailable)", message)
        if m:
            state = {"subscribed": "已订阅短按", "write timeout": "短按请求写入超时",
                     "subscription unavailable": "短按订阅不可用"}[m[2]]
            return f"1.0 会话 {m[1]} {state}"
        m = re.fullmatch(r"session=([0-9]{1,9}) DK capture latency=(0|7) windows=([0-9]{1,9}) "
                         r"min3s=([0-9]{1,7}) max3s=([0-9]{1,7}) atMost100=([0-9]{1,9})", message)
        if m:
            session, mode, count, low, high, short = map(int, m.groups())
            if (not session or not count or short > count or low > high or
                    (count == 1 and low != high) or bool(short) != (low <= 100)
                    or (short == count) != (high <= 100)):
                return
            return (f"1.0 会话 {session} 档 {mode} 共 {count} 个完整 3 秒窗口，"
                    f"有效帧最少 {low}、最多 {high}，不超过 100 帧的窗口 {short} 个。未验证头姿配对或校准")
        m = re.fullmatch(r"session=([0-9]{1,9}) DK fit latency=(0|7) fits=([0-9]{1,7}) invalid=([0-9]{1,7}) "
                         r"stalled=([0-9]{1,7}) ahead=([0-9]{1,7}) maxLagUs=([0-9]{1,12}) "
                         r"measured=([0-9]{1,7}) delayed=([0-9]{1,7}) maxQueueMs=([0-9]{1,9})", message)
        if m:
            session, mode, fits, invalid, stalled, ahead, lag, measured, delayed, queue = map(int, m.groups())
            if (not session or max(stalled, ahead, measured) > fits or delayed > measured or
                    (not measured and queue) or bool(delayed) != (queue >= 10) or (fits == ahead and lag)):
                return
            wait = (f"主线程排队 {measured} 次中至少 10 毫秒有 {delayed} 次，最长 {queue} 毫秒"
                    if measured else "无排队时间读数")
            return (f"1.0 会话 {session} 档 {mode} 回调时钟拟合 {fits} 次，无效 {invalid}，"
                    f"停滞 {stalled}，超前 {ahead}，最大滞后 {lag} 微秒，{wait}")
        m = re.fullmatch(r"session=([0-9]{1,9}) DK spacing latency=(0|7) steps=([0-9]{1,7}) "
                         r"sensorUs=([0-9]{1,7}) deliveryUs=([0-9]{1,7}) maxDeliveryUs=([0-9]{1,7}) "
                         r"burst=([0-9]{1,7}) skipped=([0-9]{1,7})", message)
        if m:
            session, mode, steps, sensor, delivery, largest, burst, skipped = map(int, m.groups())
            if (session == 0 or burst > steps or sensor > 1000000 or largest > 1000000
                    or delivery > largest or (steps and sensor < 10)):
                return
            if not steps:
                if sensor or delivery or largest:
                    return
                return f"1.0 会话 {session} 档 {mode} 暂无连续帧间隔，跳过 {skipped}"
            return (f"1.0 会话 {session} 档 {mode} 连续间隔 {steps} 次，设备均值 {sensor} 微秒，"
                    f"到达均值 {delivery} 微秒，最长 {largest} 微秒，密集到达 {burst} 次，跳过 {skipped}")
        m = re.fullmatch(r"session=(\d{1,9}) (connecting|waiting for bonded DK|timeout at CONNECTING cmd=5)", message)
        if m:
            label = {"connecting": "尝试直连", "waiting for bonded DK": "等待已配对设备广播",
                     "timeout at CONNECTING cmd=5": "连接超时"}[m[2]]
            return f"1.0 会话 {m[1]} {label}"
        m = re.fullmatch(r"session=(\d{1,9}) DK sensor accepted=(\d{1,9}) format=(\d{1,9}) crc=(\d{1,9}) "
                         r"idMismatch=(\d{1,9}) duplicate=(\d{1,9}) late=(\d{1,9}) gaps=(\d{1,9})", message)
        if m:
            return (f"1.0 会话 {m[1]} 有效 {m[2]}，格式错误 {m[3]}，校验错误 {m[4]}，"
                    f"设备不符 {m[5]}，重复 {m[6]}，过期 {m[7]}，序号不连续 {m[8]}")
        m = re.fullmatch(r"session=(\d{1,9}) DK mode acknowledged: master=(true|false) imu=(true|false) "
                         r"latency=(0|7|99)", message)
        if m:
            return f"1.0 会话 {m[1]} 已确认{'主' if m[2]=='true' else '从'}设备，通知{'开' if m[3]=='true' else '关'}，延迟档 {m[4]}"
        return
    if tag == "AndroidRuntime" and message.startswith("FATAL EXCEPTION:"):
        return "追踪器 Java 崩溃"
    if tag == "libc" and message.startswith("Fatal signal "):
        return "追踪器原生崩溃"
    if tag not in XR_EVENTS:
        return
    prefix = "校准显示 " if tag == "QPH-Cal" else "窗口预览 "
    stage = XR_EVENTS[tag].get(message)
    if stage:
        return prefix + stage
    if message in ("local_floor 0", "stage 0"):
        return prefix + ("已创建 LOCAL_FLOOR" if message.startswith("local") else "已创建 STAGE")
    if re.fullmatch(r"unsupported XR_(MND_headless|KHR_convert_timespec_time|KHR_android_create_instance|"
                    r"KHR_opengl_es_enable|FB_passthrough)", message):
        return prefix + "运行时未提供 " + message.split()[1]
    if re.fullmatch(r"(?:loader|instance|system|session|sync)_failed -?\d{1,10}", message):
        return prefix + "OpenXR 调用失败 " + message
    if re.fullmatch(r"(?:runtime|panel|capture|view|cleanup)_failed \w+", message):
        return prefix + "运行时或面板异常"


def calibration_registered(raw):
    # Only accept a matching component in the corresponding Activity resolver block.
    match = re.search(r"(?m)^[ \t]*Activity Resolver Table:[ \t]*\r?\n((?:[ \t].*\n|\r?\n)*)", raw + "\n")
    if not match:
        return False
    action = re.search(r"(?m)^([ \t]+)com\.pvr\.swift\.CALIBRATE:\s*\n"
                       r"\1[ \t]+\S+[ \t]+" + re.escape(CALIBRATION) + r"(?=\s|$)", match[1])
    return bool(action)


def floor_status(status, output):
    if not status and any(line.strip() in SETTINGS_UI for line in output.splitlines()):
        return "系统可解析 Quest 设置组件，地面条目和跳转效果待确认"
    if not status and output.strip() == "No activity found":
        return "当前用户无法解析 Quest 设置入口"
    return "未能核实 Quest 设置组件"


def permission_ui(component):
    """The permission controller in the eureka 52433670017700520 OTA."""
    return component in (PERMISSION_UI, PERMISSION_UI.replace("/.", "/com.android.permissioncontroller."))

def load_hashes(package):
    result = {}
    with zipfile.ZipFile(package) as z:
        # Before 0.2.10 there was no application-local font.
        code, = [int(line.partition("=")[2]) for line in z.read("module.prop").decode().splitlines()
                 if line.startswith("versionCode=")]
        if code >= 12 or FONT_ENTRY in z.namelist():
            if z.namelist().count(FONT_ENTRY) != 1 or hashlib.sha256(z.read(FONT_ENTRY)).hexdigest() != FONT_SHA:
                raise ValueError("Missing or invalid Connect panel font in module")
            result[PANEL_PATH] = FONT_SHA
        for tag, _ in APPS.values():
            path = f"system/app/{tag}/{tag}.apk"
            digest = hashlib.sha256()
            with z.open(path) as apk:
                for chunk in iter(lambda: apk.read(1024 * 1024), b""):
                    digest.update(chunk)
            result["/" + path] = digest.hexdigest()
        if code >= 21 or any(n.startswith(DK_ROOT[1:]) for n in z.namelist()):
            sys.path.insert(0,str(ROOT))
            from native import dk_engine_verify as engine
            expected={DK_ROOT[1:]+name for name in [*engine.assets(),engine.INPUT]}
            if {n for n in z.namelist() if n.startswith(DK_ROOT[1:])} != expected:
                raise ValueError("Missing or unexpected DK runtime files")
            for path in sorted(expected):
                if z.namelist().count(path)!=1 or z.getinfo(path).file_size>32<<20:
                    raise ValueError("Invalid DK runtime file")
                result['/'+path]=hashlib.sha256(z.read(path)).hexdigest()
            for name,digest in engine.assets().items():
                if result[DK_ROOT+name]!=digest:raise ValueError("Unexpected DK data")
    return result


def dk_runtime_status(adb, hashes):
    expected={p:h for p,h in hashes.items() if p.startswith(DK_ROOT)}
    if not expected:return None
    status,output=adb("shell","sha256sum "+" ".join(sorted(expected)),timeout=45)
    rows=[line.split() for line in output.splitlines()]
    if status or len(rows)!=len(expected) or any(len(row)!=2 for row in rows):return False
    actual={row[1]:row[0] for row in rows}
    if actual!=expected:return False
    return adb("shell","test -x "+DK_ROOT+"qph-dk-input")[0]==0


def storage_status(raw, user):
    """Report only the two original storage permissions of the active tracker.

    A temporary mount changes the APK hash before PackageManager necessarily
    sees a new manifest. Never infer a runtime grant from a requested permission.
    """
    def block(text, pattern):
        rows = text.splitlines()
        positions = [i for i, line in enumerate(rows) if re.fullmatch(pattern, line.strip())]
        if len(positions) != 1:
            return ""
        i = positions[0]
        indent = len(rows[i]) - len(rows[i].lstrip())
        end = i + 1
        while end < len(rows) and (not rows[end].strip() or
                                   len(rows[end]) - len(rows[end].lstrip()) > indent):
            end += 1
        return "\n".join(rows[i+1:end])

    packages = block(raw, "Packages:")
    package = block(packages, r"Package \[com\.pvr\.swift\](?: \([^)]*\))?:")
    requested = block(package, "requested permissions:")
    if not requested.strip():
        return "未能核实系统登记的存储权限"
    declared = {row.strip() for row in requested.splitlines()}
    runtime = ""
    if re.fullmatch(r"\d+", user):
        runtime = block(block(package, "User " + user + r":.*"), "runtime permissions:")
    def describe(action):
        permission = "android.permission." + action + "_EXTERNAL_STORAGE"
        if permission not in declared:
            return "未声明"
        values = re.findall(r"(?m)^[ \t]*" + re.escape(permission) +
                            r":[ \t]*granted=(true|false)\b([^\r\n]*)", runtime)
        if len(values) != 1:
            return "已声明，授权未知"
        grant, details = values[0]
        if grant == "true":
            return "已声明，已授权"
        fixed = re.search(r"\bflags=\[([^\]]*)\]", details)
        if fixed and re.search(r"\b(?:USER|SYSTEM|POLICY)_FIXED\b", fixed[1]):
            return "已声明，未授权，拒绝状态已固定"
        return "已声明，未授权"
    return "读取（" + describe("READ") + "），写入（" + describe("WRITE") + "）"


def fit_registered(raw):
    """Only a positive authority-to-component mapping proves registration here."""
    entries = re.findall(
        r"(?m)^[ \t]*\[com\.pvr\.swift\.fit\]:\s*Provider\{[^}\r\n]*[ \t]"
        r"([^\s}]+/[^}\s]+)[^}\r\n]*\}", raw)
    return entries == ["com.pvr.swift/dev.qph.swift.SwiftFitProvider"]


def visible_controls(section):
    """A child can still have the V flag inside an invisible/gone parent."""
    controls = set()
    hidden = None
    for row in section.expandtabs().splitlines():
        view = re.match(r"^(\s*)[\w.$]+\{[0-9a-f]+ ([VIG])[^}]*\}", row)
        if not view:
            continue
        depth = len(view[1])
        if hidden is not None and depth > hidden:
            continue
        hidden = None if view[2] == "V" else depth
        if hidden is None:
            item = re.search(r"\b(?:app|com\.pvr\.swift):id/(\w+)\b", view[0])
            if item:
                controls.add(item[1])
    return controls


def tracker_page(raw):
    """Only describe known visible widgets in the port's top Activity. Discard all other details."""
    sections = re.split(r"(?m)^[ \t]*ACTIVITY[ \t]+", raw)[1:]
    active = [s for s in sections if s.strip() and not re.search(
        r"(?m)^\s*mResumed=false\b|^\s*mResumed=[^\n]*\bm(?:Stopped|Finished)=true\b", s)]
    if any(permission_ui(s.split(None, 1)[0]) for s in active):
        # Even if the tracker is in the same dump, this can be another app's dialog.
        return "检测到系统权限请求窗口，申请应用和权限类型待目视确认"
    if any(s.split(None, 1)[0] in SETTINGS_UI for s in active):
        return "检测到 Quest 系统设置窗口，地面条目与调整结果待目视确认"
    ours = [section for section in active
            if section.startswith((TRACKER + "/com.pvr.swift.", TRACKER + "/.")) or section.split(None, 1)[0] == CALIBRATION]
    if len(ours) != 1:
        return "无法确认 Q3 追踪器当前页面"
    section = ours[0]
    activity = section.split(None, 1)[0].split("/", 1)[1]
    if activity.startswith("."):
        activity = TRACKER + activity
    if activity == "dev.qph.swift.CalibrationActivity":
        return "内部校准页面，VR 出图及校准结果待确认"
    visible = visible_controls(section)
    if "swift_system_update_content" in visible and "system_update_agree" in visible:
        return "系统升级提示"
    if activity in ("com.pvr.swift.SwiftActivity", "com.pvr.swift.SwiftAvatarActivity"):
        if {"reel_layout", "tv_sure"} <= visible:
            return "正式版身高选择器"
        where = "正式版主页" if activity == "com.pvr.swift.SwiftActivity" else "正式版独立预览窗口"
        if {"swift_avatar_holder", "swift_adjust_floor"} <= visible:
            return where + "，预览容器和调整地面按钮可见"
        if activity == "com.pvr.swift.SwiftAvatarActivity":
            return where + "，按钮和模型待确认"
    if activity == "com.pvr.swift.cover.CoverActivity":
        if {"wear_mode_recyclerview", "confirm_button"} <= visible:
            return "正式版佩戴模式选择页"
        if {"cover_title", "start_use_swift2"} <= visible:
            return "原版引导页，正式版入口可见"
    if activity == "com.pvr.swift.SwiftActivity" and "swift_main_wear_mode" in visible:
        return "正式版主页"
    if activity == "com.pvr.swift.privacy.PrivacyActivity":
        return "隐私页"
    if activity == "com.pvr.swift.MainV1Activity":
        return "开发版窗口，具体页面待核对"
    return "Q3 追踪器窗口，页面待核对"


def user_apk(package, output):
    """Accept just a single package manager base path. Never echo its install token."""
    if package not in APPS:
        return
    match = re.fullmatch(r"package:(/data/app/(?:~~[A-Za-z0-9_=-]+/)?" + re.escape(package) +
                         r"-[A-Za-z0-9_=-]+/base\.apk)", output)
    if match:
        return match[1]


def check(serial, module=None, tracker_ui=False, xr_seconds=None, installed=False):
    if installed and not module:
        module = DEFAULT
    tracker_ui = tracker_ui or xr_seconds is not None
    def adb(*args, timeout=12):
        result = subprocess.run(["adb", "-s", serial, *args], text=True, capture_output=True, timeout=timeout)
        return result.returncode, result.stdout.strip()

    status, state = adb("get-state")
    if status or state != "device":
        print("ADB 未授权或未连接，请核对指定设备和头显内的授权提示。")
        return 2
    for key, expected in [("ro.product.device", "eureka"), ("ro.build.version.sdk", "34"),
                          ("ro.product.cpu.abi", "arm64-v8a"), ("sys.boot_completed", "1")]:
        status, value = adb("shell", "getprop", key)
        print(key, value)
        if status or value != expected:
            print("设备与当前模块不匹配或尚未完成启动。")
            return 3
    for key in ("ro.product.model", "ro.build.version.incremental"):
        print(key, adb("shell", "getprop", key)[1])
    status, power = adb("shell", "dumpsys battery")
    battery = None if status else battery_status(power)
    if battery and battery["empty"]:
        print("头显电量已耗尽，暂停联调。")
        return 8
    print("头显电量", str(battery["percent"]) + "%" if battery else "未知")
    magisk_status, magisk = adb("shell", "magisk -v 2>/dev/null")
    print("Magisk", "shell 中不可见" if magisk_status else magisk)
    _, features = adb("shell", "pm list features")
    print(*[s for s in features.splitlines() if "bluetooth_le" in s or "vr.app.hybrid" in s], sep="\n")
    _, result = adb("shell", "service list")
    tags = ("peripheral_service", "pvr.istationservice", "hardware.station.istation", "pvrtracking", "syncboss")
    visible = [s.strip() for s in result.splitlines() if any(key in s.lower() for key in tags)]
    print("匹配的服务", visible)
    status, packages = adb("shell", "pm list packages -u")
    if status or "package:android" not in packages.splitlines():
        print("无法取得系统软件包列表。")
        return 4
    conflict = False
    failed = False
    hashes = load_hashes(module) if module else {}
    for package, (tag, activity) in APPS.items():
        if tracker_ui and tag != "QPHTracker":
            continue
        path = f"/system/app/{tag}/{tag}.apk"
        _, current = adb("shell", "pm path " + package)
        data_path = user_apk(package, current) if installed else None
        if current and current != "package:" + path and not data_path:
            print(package, "已有其他安装路径。请保留已安装的应用。")
            conflict = True
            continue
        if not current:
            if "package:" + package in packages.splitlines():
                print(package, "有同名软件包记录，未检测到可用安装路径。")
                conflict = True
            else:
                print(package, "未注册")
            failed = True
            continue
        print(package, "用户区测试安装，仅核对活动 APK，不证明模块挂载" if data_path else path)
        if not module:
            print("检测到预期路径，使用 --verify 比对本地 ZIP 和启动组件。")
            continue
        status, output = adb("shell", "sha256sum " + (data_path or path), timeout=45)
        if status or output.split()[:1] != [hashes[path]]:
            print("无法核实活动 APK 或文件与本地 ZIP 不一致。")
            failed = True
            continue
        if tag == "QPHConnect" and PANEL_PATH in hashes:
            status, output = adb("shell", "sha256sum " + PANEL_PATH, timeout=20)
            if status or output.split()[:1] != [hashes[PANEL_PATH]]:
                print("互联原版 VR 面板字体缺失或不匹配。需同时挂载互联 APK 及同目录的字体。")
                failed = True
                continue
            print("互联应用目录内的原版 VR 面板字体 SHA-256 匹配。")
        component = package + "/" + activity
        status, output = adb("shell", "cmd package resolve-activity --brief --user current -n " + component)
        full = package + "/" + package + activity if activity.startswith(".") else component
        short = full.replace(package + "/" + package + ".", package + "/.")
        if status or not any(line in (component, full, short) for line in output.splitlines()):
            print("系统无法解析启动组件", component)
            failed = True
            continue
        print("SHA-256 匹配，系统可解析", component)
        if tag == "QPHTracker":
            runtime=dk_runtime_status(adb,hashes)
            if runtime is False:
                print("1.0 原厂输入文件缺失、不匹配或无执行位。单装 APK 无法提供这些文件。")
                failed=True
            elif runtime is True:
                print("1.0 原厂输入文件 SHA-256 与执行位匹配。应用内启动、校准和姿态另验。")
    if "package:dev.qph.swiftapp" in packages.splitlines():
        print("检测到旧版 Q3 应用记录。原包名版使用独立数据目录。")
    if conflict:
        return 4
    if module and failed:
        print("尚未核实所选应用。仅有 Magisk 管理器或已暂存的 ZIP 无法证明应用已激活。")
        return 5
    if tracker_ui:
        if failed:
            return 5
        status, user = adb("shell", "am get-current-user")
        if status:
            user = ""
        status, installed_tracker = adb("shell", "dumpsys package com.pvr.swift")
        permissions = storage_status("" if status else installed_tracker, user)
        print("系统登记的存储权限", permissions)
        if "未声明" in permissions:
            print("系统登记的清单仍缺少存储权限。仅替换 APK 可能未刷新权限声明。")
        if "已固定" in permissions:
            print("系统可能直接返回拒绝，未更改权限或标志。")
        print("身高服务登记", "已找到本应用的组件" if not status and fit_registered(installed_tracker)
              else "未能核实，0.2.21 可使用同一份应用私有设置")
        print("内部校准入口", "已登记" if not status and calibration_registered(installed_tracker)
              else "未能核实，请检查是否已刷新清单")
        print(floor_status(*adb("shell", FLOOR_QUERY)))
        status, handler = adb("shell", "cmd package resolve-activity --brief --user current "
                              "-a android.content.pm.action.REQUEST_PERMISSIONS")
        if not status and any(permission_ui(line.strip()) for line in handler.splitlines()):
            print("系统可解析权限申请组件，实际弹窗仍需核对。")
        else:
            print("未核实固件所示的权限申请组件，不能据此判断系统是否弹窗。")
        status, top = adb("shell", "dumpsys activity top")
        if status:
            print("未能读取页面。")
            return 7
        print("页面快照", tracker_page(top))
        print("只核对追踪器。控件快照无法证明配对、实际画面或点击成功。")
        if xr_seconds is not None:
            print("仅观察本次新增阶段，未启动页面。接口返回不证明模型动作或校准成功。")
            return observe(serial, xr_seconds, TRACKER, "Q3 追踪器", xr_event)
        return 0
    if not module and (magisk_status != 0 or not magisk):
        print("安装前请确认现有 Magisk 环境正常工作。")
        return 6
    return 0

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="authorized adb serial or host:port")
    parser.add_argument("--verify", nargs="?", const=DEFAULT, type=Path,
                        help="compare selected APKs against a module ZIP and resolve their activities")
    parser.add_argument("--tracker-ui", action="store_true",
                        help="only check QPHTracker and identify its current page without starting it")
    parser.add_argument("--installed", action="store_true",
                        help="allow Android /data/app test installs and always verify against the module")
    parser.add_argument("--xr-seconds", type=int,
                        help="also watch new tracker floor, calibration and window events (implies --tracker-ui)")
    args = parser.parse_args()
    if args.xr_seconds is not None and args.xr_seconds <= 0:
        parser.error("--xr-seconds 应为正整数")
    try:
        sys.exit(check(args.serial, args.verify, args.tracker_ui, args.xr_seconds, args.installed))
    except subprocess.TimeoutExpired:
        sys.exit("ADB 超时，未改动头显。")
    except (KeyError, OSError, ValueError, subprocess.SubprocessError, zipfile.BadZipFile):
        sys.exit("无法读取模块、头显或日志流，未改动头显。")
