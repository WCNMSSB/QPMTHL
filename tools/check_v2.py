#!/usr/bin/env python3
"""只读比较 Neo3 原厂 V2 和 Quest 3 的服务状态。无需 root，不启动配对或应用。"""
import argparse
import json
import re
import subprocess
import time

# Only these public service names / binary paths are queried. The digests
# come from the project's Quest 3 OTA (eureka 52433670017700520).
SERVICES = ("PicoStation-new", "pvrtracking", "pxrcontrollerservice", "peripheral_service")
QUEST_FILES = {
    "/odm/lib64/vendor.oculus.hardware.sensors@1.0.so":
        "67c5b15177cf6b7590e54e5f25af94b0fbe3b02ef42fceb783dedb226cd306e1",
    "/system_ext/lib64/vendor.oculus.hardware.sensors@1.0.so":
        "4494c2563d6f3b32c02914bd9a8dd2f2bed15373ffb9ad7f35da0a79174c30af",
    "/odm/firmware/syncboss-app.bin":
        "95d834a47cef31426eafd4b804eaabe22ec559eacb4ef82df060194c247a6e2e",
    "/odm/lib64/libsyncboss.so": "d849bd3625183a805cce5459f95b2cf070230bc8effe310277230351a3fe63a2",
    "/odm/lib64/libsyncbossmanager.so": "0dccc96c51f789168f27240c5a27099cc03db3f1f5a9e2ec7195d121f8c79456",
    "/system_ext/lib64/libvrsensors-hidlwrapper.so": "7ada480b78ecef3514a76975fb1088ec1c85e0b301459707d9deb7f413f0a213",
    "/odm/bin/hw/vendor.oculus.hardware.sensors@1.0-service":
        "66485165909b4b3fb04648600098948babfdd89af77b0ba704d7833da366ac17",
}
APP = "com.pvr.swift"
ROLES = {0: "未分配", 1: "左脚", 2: "右脚", 3: "腰", 4: "左大腿", 5: "右大腿",
         6: "左腕", 7: "右腕", 8: "左上臂", 9: "右上臂"}
STATES = {0: "未校准", 1: "已校准", 2: "校准偏移，需复核"}
OPTIONS = {
    "sys_tracking_tracker_wear_mode": "wearMode",
    "sys_tracking_tracker_waist_position": "waistPosition",
    "com.pvr.swift.upper.limit": "limit",
    "sys_tracking_enable_standalone_mode_tracker": "standalone",
    "sys_tracking_disable_tracker_stillness_detection": "disableStillness",
}
FIELDS = {
    "SwiftVersion": "version", "mSwiftAlgInit": "initialized",
    "mSwiftCalibState": "calibration", "mTrackerConnectCount": "connected",
    "mTrackerCalibrateCount": "calibratedCount", "mBindTrackerCount": "bound",
    "mAlgRuningBodyTracking": "running",
}


def battery_status(raw):
    """Use only the live Android battery service. Never treat missing data as 0%."""
    def value(key):
        matches = re.findall(r"(?m)^\s*" + key + r":\s*(\d{1,4})\s*$", raw)
        return int(matches[0]) if len(matches) == 1 else None

    level, scale = value("level"), value("scale")
    if (level is None or not scale or not 0 <= level <= scale
            or "UPDATES STOPPED" in raw or "present: false" in raw):
        return None
    return {"percent": round(100 * level / scale, 1), "empty": level == 0}


def tracker_rows(raw):
    """Read only the whitelisted counters from the Neo3 TrackerInfo section."""
    section = re.search(r"(?ms)^[ \t]*TrackerInfo[ \t]*\r?\n(.*?)^[ \t]*TrackerPosition\b", raw)
    if not section:
        return None
    rows = []
    for line in section[1].splitlines():
        if "online " not in line:
            continue
        # Never capture the identifiers between 'online' and 'battery'.
        record = re.search(r"\bonline ([01])\b.*?\bbattery (-?\d{1,3}) chargeStatus (-?\d{1,3}) "
                           r"bindStatus ([01]) position (\d{1,2})\b", line)
        if not record:
            return None
        online, power, charging, bound, position = map(int, record.groups())
        if not bound:
            continue
        if len(rows) == 5:
            raise ValueError("too many bound trackers")
        # Zero means the 5% icon. Offline rows may retain a very old sample.
        code = power if online and 0 <= power <= 10 else None
        rows.append({"online": bool(online), "position": position,
                     "role": ROLES.get(position, "未知"), "batteryCode": code,
                     "iconPercent": None if code is None else (code * 10 or 5),
                     "chargingCode": charging if online else None})
    return rows


def snapshot(raw):
    # 5.13.7 prints "%dmBindTrackerCount" without the separating space.
    raw = raw.replace("mBindTrackerCount", " mBindTrackerCount")
    data = {}
    for token, label in FIELDS.items():
        values = re.findall(r"\b" + token + r"\s+(-?\d{1,3})\b", raw)
        if len(values) != 1:
            raise ValueError("missing or ambiguous tracking counters")
        data[label] = int(values[0])
    if data["version"] != 2:
        raise ValueError("not V2")
    # Only consume the position in each known row. Never retain a tracker ID.
    positions = [int(v) for v in re.findall(
        r"(?m)^[ \t]*trackerId [0-9]+, position ([0-9]{1,2})[ \t\r]*$", raw)]
    if len(positions) > 5:
        raise ValueError("unexpected position count")
    data["positions"] = positions
    data["roles"] = [ROLES.get(n, "未知") for n in positions]
    data["state"] = STATES.get(data["calibration"], "未知")
    rows = tracker_rows(raw)
    data["devices"] = rows
    consistent = (rows is not None and len(rows) == data["bound"]
                  and sum(row["online"] for row in rows) == data["connected"])
    data["rowsConsistent"] = consistent if rows is not None else None
    # A live algorithm, cached position codes and bound count can all survive
    # loss of calibration. This is a reference check, not proof of game output.
    for key, roles in (("twoPointReady", [1, 2]), ("threePointReady", [1, 2, 3])):
        data[key] = (
            data["initialized"] == data["running"] == data["calibration"] == 1
            and data["connected"] == data["calibratedCount"] == data["bound"] == len(roles)
            and sorted(positions) == roles and consistent
            and sorted(row["position"] for row in rows) == roles)
    return data


def log_summary(raw, pid, since, until):
    """Parse selected records of one process. Old observations never override dumpsys."""
    options, changes = {}, []
    last_devices = None
    line_re = re.compile(r"^\s*(\d{10}\.\d{1,9})\s+(\d+)\s+\d+\s+[VDIWEF]\s+"
                         r"(SwiftVM|Utils|SwiftUtils|TrackingClient)\s*:\s*(.*)$")
    for line in raw.splitlines():
        m = line_re.fullmatch(line)
        if not m or m[2] != pid or not since < float(m[1]) <= until:
            continue
        tag, message = m[3], m[4]
        if tag in ("Utils", "SwiftUtils"):
            pair = re.fullmatch(r"getConfig, ([a-z_.]+) ([0-9])", message)
            if pair and pair[1] in OPTIONS:
                options[OPTIONS[pair[1]]] = int(pair[2])
        elif tag == "TrackingClient":
            status = re.fullmatch(r"onSwiftStatusChange calibState (-?\d{1,3}), calibReason (-?\d{1,3}), "
                                  r"bodyTrackState (-?\d{1,3}), bodyTrackReason (-?\d{1,3})", message)
            if status:
                state, reason, body, body_reason = map(int, status.groups())
                changes.append(dict(offsetMs=round((float(m[1])-since)*1000),
                                    calibration=state, reason=reason, bodyState=body, bodyReason=body_reason))
        elif tag == "SwiftVM" and message.startswith("syncDevices filtered [") and message.endswith("]"):
            blocks = re.findall(r"SwiftDevice\{([^{}]+)\}", message)
            if len(blocks) > 5 or (not blocks and message != "syncDevices filtered []"):
                continue
            rows = []
            for block in blocks:
                head = re.match(r"connectState=([01]), position=([0-9]), bindState=1,", block)
                power = re.search(r", chargeStatus=(-?\d{1,3}), battery=(-?\d{1,3}),", block)
                if not head or not power:
                    break
                rows.append(dict(online=bool(int(head[1])), position=int(head[2]),
                                 chargingCode=int(power[1]), batteryCode=int(power[2])))
            else:
                last_devices = rows
    return {"options": options, "callbacks": changes, "lastListedDevices": last_devices}


def service_summary(raw, pid, since, until):
    """Report events separately from the current sample, even if the UI is closed."""
    records = []
    line_re = re.compile(r"^\s*(\d{10}\.\d{1,9})\s+(\d+)\s+\d+\s+[IWEF]\s+"
                         r"(?:PvrTrackingService-MCUTracker|SWIFT2\.0|AlgSwiftTracking)\s*:\s*(.*)$")
    connect_times = []
    for line in raw.splitlines():
        match = line_re.fullmatch(line)
        if not match or match[2] != pid or not since < float(match[1]) <= until:
            continue
        message = match[3]
        ms = round((float(match[1]) - since) * 1000)
        offline = re.search(r"\btracker_offline_status tracker \d+, calibstate (-?\d), "
                            r"offline is_charge ([01]) is_static ([01]) is_stand_by ([01]) "
                            r"is_timeout ([01])\b", message)
        change = re.search(r"\bnotifySwiftStatusChange calibState (-?\d{1,3}), calibReason (-?\d{1,3}), "
                           r"bodyTrackState (-?\d{1,3}), bodyTrackReason (-?\d{1,3})\b", message)
        if offline:
            state, charging, still, standby, timeout = map(int, offline.groups())
            event = dict(event="previousOffline", calibration=state, charging=bool(charging),
                         still=bool(still), standby=bool(standby), timeout=bool(timeout))
        elif "is loss date in disconnect so change to uncalibrate" in message:
            event = dict(event="calibrationLostOnDisconnect")
        elif change:
            state, reason, body, body_reason = map(int, change.groups())
            event = dict(event="status", calibration=state, reason=reason, bodyState=body,
                         bodyReason=body_reason, state=STATES.get(state, "未知"))
        elif "onMessageReceived, resetCalib" in message:
            event = dict(event="calibrationReset")
        elif re.search(r"\btrackerConnectCallback\b", message):
            event = dict(event="connectCallback")
            connect_times.append(ms)
        elif re.search(r"\btracker \d+ power off, change to uncalibrated\b", message):
            event = dict(event="powerOffCalibrationLost")
        elif "swiftChangeToUncalibrated we get calibrate info lost from tracker" in message:
            event = dict(event="trackerReportedCalibrationLost")
        else:
            continue
        records.append(dict(offsetMs=ms, **event))
    # Count callbacks, never infer the number of distinct devices from the log.
    return {"events": records, "connectionCallbacks": len(connect_times),
            "callbackSpanMs": connect_times[-1] - connect_times[0] if len(connect_times) > 1 else None}


def device_reader(serial):
    def read(*args):
        result = subprocess.run(["adb", "-s", serial, "shell", "-T", *args],
                                capture_output=True, timeout=12, check=True)
        return result.stdout.decode(errors="replace").strip()
    return read


def identify(read):
    device = read("getprop", "ro.product.device")
    sdk = read("getprop", "ro.build.version.sdk")
    if device == "eureka" and sdk == "34":
        return "Quest 3"
    if (device == "PICOA7H10" and sdk == "29"
            and read("getprop", "ro.product.model") == "Pico Neo 3"):
        return "Neo3"
    raise ValueError("unsupported device")


def inventory(read, model):
    services = {}
    for name in SERVICES:
        output = read("service", "check", name)
        known = {"Service " + name + ": found": True, "Service " + name + ": not found": False}
        services[name] = known.get(output)
    result = {"model": model, "services": services}
    if model == "Quest 3":
        result["referenceBuild"] = read("getprop", "ro.build.version.incremental") == "52433670017700520"
        result["syncbossSPI"] = read("cat", "/sys/bus/spi/devices/spi0.0/modalias") == "spi:syncboss-spi"
        result["matchingFiles"] = sum(
            read("sha256sum", path).split()[:1] == [digest] for path, digest in QUEST_FILES.items())
        result["checkedFiles"] = len(QUEST_FILES)
    else:
        result["referenceBuild"] = read("getprop", "ro.build.display.id") == "5.13.7"
    return result


def recent(read, seconds):
    # One window for both exact process names. Collect neither raw rows nor identifiers.
    names = read("ps", "-A", "-o", "PID,NAME")
    end = read("date", "+%s.%N")
    if not re.fullmatch(r"\d{10}\.\d{9}", end):
        raise ValueError("invalid time")
    since = int(end[:10]) - seconds
    stamp = str(since) + end[10:]
    def process(name, parser, *tags):
        pids = re.findall(r"(?m)^[ \t]*(\d+)[ \t]+" + re.escape(name) + r"[ \t\r]*$", names)
        if len(pids) != 1:
            return None
        pid = pids[0]
        try:
            raw = read("logcat", "-d", "-b", "main", "-v", "epoch", "--pid="+pid, "-t", stamp,
                       "-s", *tags)
            if read("pidof", name) == pid:
                return parser(raw, pid, float(stamp), float(end))
        except subprocess.CalledProcessError:
            # Do not let a foreground process exiting discard a service observation.
            return None
        return None
    return {"appHistory": process(APP, log_summary, "TrackingClient:I", "SwiftVM:I", "Utils:I",
                                  "SwiftUtils:I"),
            "serviceHistory": process("pvrtrackingservice", service_summary,
                                      "PvrTrackingService-MCUTracker:I", "SWIFT2.0:I",
                                      "AlgSwiftTracking:I")}


def show(data):
    print(json.dumps(data, ensure_ascii=False, separators=(",", ":")), flush=True)


def check(read, seconds=0, history=0, peer=None):
    model = identify(read)
    readers = {model: read}
    if peer is not None:
        other = identify(peer)
        if other == model:
            raise ValueError("duplicate model")
        readers[other] = peer

    def power_check():
        batteries = {name: battery_status(reader("dumpsys", "battery"))
                     for name, reader in readers.items()}
        if any(b and b["empty"] for b in batteries.values()):
            show({"batteries": batteries, "paused": True})
            return None
        return batteries

    power = power_check()
    if power is None:
        return 4
    info = inventory(read, model)
    show(dict(info, batteries=power))
    if model == "Quest 3":
        print("仅核查 Quest 服务和文件，未扫描或配对。硬件匹配不能证明 V2 兼容。")
        if not seconds:
            return 0
    elif not info["referenceBuild"] or info["services"].get("pvrtracking") is not True:
        print("Neo3 服务或系统版本不符，未解析追踪状态。")
        return 3
    start = time.monotonic()
    checked = start
    previous = None
    while True:
        now = time.monotonic()
        if now-checked >= 15 or (seconds and now-start >= seconds):
            power = power_check()
            if power is None:
                return 4
            checked = now
        state = snapshot(read("dumpsys", "-t", "4", "pvrtracking")) if model == "Neo3" else None
        elapsed = time.monotonic()-start
        if previous != (state, power) or elapsed >= seconds:
            show({"elapsedSec": round(elapsed, 2), "current": state, "batteries": power})
            previous = (state, power)
        if elapsed >= seconds:
            break
        time.sleep(min(2, seconds-elapsed))
    if history and model == "Neo3":
        show({"recentSeconds": history, **recent(read, history)})
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="本次已授权的 ADB 目标")
    parser.add_argument("--peer", help="同步检查另一台已授权头显的电量，主目标选 Neo3 可同时看追踪器")
    parser.add_argument("--watch", type=int, default=0, help="持续只读观察秒数，默认只查一次")
    parser.add_argument("--recent", type=int, default=0, help="另查最近 1 至 900 秒的 Neo3 应用和服务日志，默认不读")
    args = parser.parse_args()
    if (not args.serial.strip() or (args.peer is not None and not args.peer.strip())
            or args.watch < 0 or not 0 <= args.recent <= 900):
        parser.error("请检查设备和时间范围")
    try:
        return check(device_reader(args.serial), args.watch, args.recent,
                     device_reader(args.peer) if args.peer else None)
    except (ValueError, OSError, subprocess.SubprocessError):
        print("设备、服务或输出格式未能核实。已停止读取，没有更改设备。")
        return 2
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
