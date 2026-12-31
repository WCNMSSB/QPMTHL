"""Sanitized Neo3 snapshots, log timelines and read-only device boundaries."""
import contextlib
import io
import json
from pathlib import Path
import subprocess
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools import check_v2 as v2


def dump(roles=(2, 1, 3), online=None, state=1, running=1, levels=(9, 8, 6)):
    count = len(roles)
    live = count if online is None else online
    header = (f"SwiftVersion 2\nmSwiftAlgInit 1 mSwiftCalibState {state} "
              f"mTrackerConnectCount {live} mTrackerCalibrateCount {count}mBindTrackerCount {count} "
              f"mAlgRuningBodyTracking {running}\nTrackerInfo\n")
    cards = "".join(f"42, online {int(i < live)} sn hidden bond_status 1 softwareVer v addr private "
                    f"battery {levels[i]} chargeStatus 0 bindStatus 1 position {role} bracketstatus 1\n"
                    for i, role in enumerate(roles))
    positions = "".join(f"trackerId {8000+i}, position {p}\n" for i, p in enumerate(roles) if p)
    return header + cards + "TrackerPosition\n" + positions + "left battery 2, right battery 4"


def event(ms, message, pid=19, tag="PvrTrackingService-MCUTracker"):
    return f"{1700000000 + ms / 1000:.3f} {pid} 234 I {tag} : {message}\n"


class SnapshotTests(unittest.TestCase):
    def test_bound_count_not_calibration(self):
        online = v2.snapshot(dump())
        self.assertTrue(online["threePointReady"])
        self.assertEqual(online["roles"], ["右脚", "左脚", "腰"])
        self.assertEqual([d["iconPercent"] for d in online["devices"]], [90, 80, 60])
        text = json.dumps(online)
        for value in ("hidden", "private", "8001", "trackerId"):
            self.assertNotIn(value, text)
        self.assertFalse(v2.snapshot(dump(state=2))["threePointReady"])
        self.assertFalse(v2.snapshot(dump(running=0))["threePointReady"])
        lost = v2.snapshot(dump((0, 0, 0), state=0, running=0))
        self.assertEqual(lost["calibratedCount"], 3)
        self.assertEqual(lost["positions"], [])
        self.assertFalse(lost["threePointReady"])
        self.assertEqual([d["role"] for d in lost["devices"]], ["未分配"] * 3)

    def test_role_mismatch_and_partial_output(self):
        self.assertTrue(v2.snapshot(dump((2, 1)))["twoPointReady"])
        self.assertFalse(v2.snapshot(dump((1, 1, 3)))["threePointReady"])
        self.assertFalse(v2.snapshot(dump().replace("position 2 bracket", "position 0 bracket"))["threePointReady"])
        self.assertFalse(v2.snapshot(dump().replace("TrackerInfo", "Other"))["threePointReady"])
        self.assertFalse(v2.snapshot(dump().replace("online 1", "online 0", 1))["threePointReady"])
        for raw in ("", dump().replace("SwiftVersion 2", "SwiftVersion 1"), dump() + "\nSwiftVersion 2"):
            with self.assertRaises(ValueError):
                v2.snapshot(raw)

    def test_battery_bucket_and_stale_records(self):
        offline = v2.snapshot(dump(online=0))
        self.assertTrue(offline["rowsConsistent"])
        self.assertFalse(offline["threePointReady"])
        for row in offline["devices"]:
            self.assertIsNone(row["batteryCode"])
            self.assertIsNone(row["iconPercent"])
            self.assertIsNone(row["chargingCode"])
        icons = lambda levels: [d["iconPercent"] for d in v2.snapshot(dump(levels=levels))["devices"]]
        self.assertEqual(icons((-1, 0, 10)), [None, 5, 100])
        self.assertEqual(icons((11, -7, 1)), [None, None, 10])

    def test_power_unknown_and_zero(self):
        self.assertEqual(v2.battery_status("level: 22\n scale: 50"), {"percent": 44, "empty": False})
        self.assertTrue(v2.battery_status("  level: 0\n scale: 100")["empty"])
        for raw in ("", "level: 0", "level: 1\nscale: 0", "level: 100\nscale: 90",
                    "UPDATES STOPPED\nlevel: 0\nscale: 100", "level: 0\nlevel: 1\nscale: 100",
                    "present: false\nlevel: 0\nscale: 100"):
            self.assertIsNone(v2.battery_status(raw))


class HistoryTests(unittest.TestCase):
    def test_reconnect_and_status_reason_are_distinct(self):
        msg = "notifySwiftStatusChange calibState {}, calibReason 2, bodyTrackState 0, bodyTrackReason 0"
        text = event(20, msg.format(2))
        for delay in (100, 3932, 8272):
            text += event(delay, "trackerConnectCallback: hidden")
            text += event(delay, "tracker_offline_status tracker 38, calibstate 0, offline is_charge 0 "
                                 "is_static 0 is_stand_by 1 is_timeout 0")
            text += event(delay, "connected tracker sn=[private] is loss date in disconnect so change to uncalibrate")
            text += event(delay, "onMessageReceived, resetCalib")
            text += event(delay, msg.format(0))
        text += event(-5, msg.format(1)) + event(10001, "trackerConnectCallback")
        text += event(123, msg.format(1), pid=2) + event(456, msg.format(1), tag="unrelated")
        result = v2.service_summary(text, "19", 1700000000, 1700000010)
        self.assertEqual(result["connectionCallbacks"], 3)
        self.assertEqual(result["callbackSpanMs"], 8172)
        records = result["events"]
        self.assertEqual([r["calibration"] for r in records if r["event"] == "status"], [2, 0, 0, 0])
        self.assertEqual(sum(r.get("standby", False) for r in records), 3)
        self.assertEqual(sum(r["event"] == "calibrationLostOnDisconnect" for r in records), 3)
        self.assertNotIn("private", json.dumps(result))
        self.assertNotIn("hidden", json.dumps(result))

    def test_app_log_accepted_only_for_exact_process_and_window(self):
        sample = "syncDevices filtered [SwiftDevice{connectState=1, position=2, bindState=1, sn=hidden, chargeStatus=0, battery=9, name=private}]"
        data = event(0, sample, tag="SwiftVM") + event(20, sample, tag="SwiftVM", pid=17)
        data += event(30, "getConfig, com.pvr.swift.upper.limit 5", tag="Utils")
        data += event(31, "getConfig, garbage 7", tag="Utils")
        received = v2.log_summary(data, "19", 1700000000, 1700000001)
        self.assertIsNone(received["lastListedDevices"])
        self.assertEqual(received["options"], {"limit": 5})
        received = v2.log_summary(event(25, sample, tag="SwiftVM"), "19", 1700000000, 1700000001)
        self.assertEqual(received["lastListedDevices"][0]["batteryCode"], 9)
        self.assertNotIn("private", json.dumps(received))

    def test_service_only_when_ui_missing_or_restarted(self):
        for ui_pid in (None, "9", "gone"):
            def read(*args):
                if args[0] == "ps":
                    return ("19 pvrtrackingservice\n5 com.pvr.swift.service\n" +
                            ("7 com.pvr.swift\n" if ui_pid else ""))
                if args[0] == "date":
                    return "1700000001.000000000"
                if args[0] == "logcat":
                    self.assertIn("-d", args)
                    self.assertIn("-s", args)
                    self.assertIn("1700000000.000000000", args)
                    return event(650, "trackerConnectCallback")
                if args == ("pidof", "pvrtrackingservice"):
                    return "19"
                if args == ("pidof", "com.pvr.swift"):
                    if ui_pid == "gone":
                        raise subprocess.CalledProcessError(1, [])
                    return ui_pid
                self.fail(args)
            report = v2.recent(read, 1)
            self.assertIsNone(report["appHistory"])
            self.assertEqual(report["serviceHistory"]["connectionCallbacks"], 1)


class ReadOnlyTests(unittest.TestCase):
    @staticmethod
    def fake(neo=False, level=45):
        props = {"ro.product.device": "PICOA7H10" if neo else "eureka",
                 "ro.build.version.sdk": "29" if neo else "34",
                 "ro.product.model": "Pico Neo 3", "ro.build.display.id": "5.13.7",
                 "ro.build.version.incremental": "52433670017700520"}
        def read(*args):
            if args[0] == "getprop":
                return props[args[1]]
            if args == ("dumpsys", "battery"):
                return f"level: {level}\nscale: 100"
            if args[:2] == ("service", "check") and args[2] in v2.SERVICES:
                return "Service " + args[2] + (": found" if neo else ": not found")
            if args == ("cat", "/sys/bus/spi/devices/spi0.0/modalias"):
                return "spi:syncboss-spi"
            if args[0] == "sha256sum":
                return v2.QUEST_FILES[args[1]]
            if neo and args == ("dumpsys", "-t", "4", "pvrtracking"):
                return dump()
            raise AssertionError(args)
        return read

    def test_quest_read_only_and_peer_pause(self):
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(v2.check(self.fake()), 0)
        self.assertEqual(json.loads(output.getvalue().splitlines()[0])["matchingFiles"], 7)
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(v2.check(self.fake(True), history=120, peer=self.fake(level=0)), 4)
        self.assertTrue(json.loads(output.getvalue())["paused"])
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(v2.check(self.fake(True), peer=self.fake()), 0)
        self.assertTrue(json.loads(output.getvalue().splitlines()[-1])["current"]["threePointReady"])
        with self.assertRaises(ValueError):
            v2.check(self.fake(), peer=self.fake())
        with self.assertRaises(ValueError):
            v2.check(lambda *args: "unknown")


if __name__ == "__main__":
    unittest.main()
