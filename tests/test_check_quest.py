"""Extract only Swift page evidence from a sanitized Android activity dump."""
import contextlib
import io
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools import check_quest as quest
from tools import check_connect as log


def window(*views, activity="cover.CoverActivity", package="com.pvr.swift"):
    top = f"  ACTIVITY {package}/com.pvr.swift.{activity} private\n"
    return top + "".join("    android.widget.TextView{abc123 V.ED..... ........ 0,0-30,30 "
                         f"#7f001234 app:id/{name}}}\n" for name in views)


class QuestUiTests(unittest.TestCase):
    def test_runtime_files_and_execute_permission(self):
        path=quest.DK_ROOT+'qph-dk-input'
        hashes={path:'a'*64,quest.DK_ROOT+'libs/libSNPE.so':'b'*64}
        good=''.join(digest+'  '+name+'\n' for name,digest in sorted(hashes.items()))
        for status,output,executable,expected in [(0,good,0,True),(0,good,1,False),
                (1,good,0,False),(0,good+good,0,False),(0,good.replace('a'*64,'c'*64),0,False),
                (0,good.replace('libSNPE','private'),0,False),(0,'private',0,False)]:
            read=Mock(side_effect=[(status,output),(executable,'')])
            self.assertEqual(quest.dk_runtime_status(read,hashes),expected)
        read=Mock()
        self.assertIsNone(quest.dk_runtime_status(read,{'/other.apk':'a'*64}))
        read.assert_not_called()

    def test_only_exact_active_android_apk(self):
        name="com.pvr.swift"
        path="/data/app/~~PRIVATE_==/com.pvr.swift-PRIVATE_b-==/base.apk"
        result="package:"+path
        self.assertEqual(quest.user_apk(name,result),path)
        self.assertEqual(quest.user_apk(name,result.replace("~~PRIVATE_==/","")),path.replace("~~PRIVATE_==/",""))
        for bad in (result+"\n"+result,result+" X",result.replace(name,"dev.qph.swiftapp"),
                    result.replace("PRIVATE_b","../file"),result.replace("base.apk","split.apk")):
            self.assertIsNone(quest.user_apk(name,bad))
    def test_dk_sw097(self):
        gate = "DK input gate samples=2 fast=2 factory=2 home=1"
        failure = "DK input unavailable operation=initialize reason=io exit=22 deadline=false"
        for tag, messages in (("QPH-Swift", [gate, gate.replace("factory=2","factory=0"), failure,
                failure.replace("22","running"), "DK preparation timeout stage=header",
                "DK factory block SW097 optional", "DK calibration rejected factory", "DK idle links held",
                "DK short press highlighted", "DK short press offscreen"]),
                ("QphDk", ["session=1 button "+s for s in ("subscribed","write timeout","subscription unavailable")])):
            for msg in messages:
                self.assertIn("1.0",quest.xr_event(tag,msg))
                self.assertIsNone(quest.xr_event(tag,msg+" private"))
        for bad in (gate.replace("factory=2","factory=3"), gate.replace("samples=2","samples=0"),
                    gate.replace("home=1","home=9"), failure.replace("initialize","private"),
                    failure.replace("io exit","private exit"), failure.replace("22","256"),
                    "DK preparation timeout stage=private"):
            self.assertIsNone(quest.xr_event("QPH-Swift",bad))
        self.assertIsNone(quest.xr_event("QphDk","session=0 button subscribed"))

    def test_dk_anonymous(self):
        stats = "session=4 DK sensor accepted=25 format=1 crc=2 idMismatch=3 duplicate=4 late=5 gaps=6"
        self.assertEqual(quest.xr_event("QphDk", stats),
                         "1.0 会话 4 有效 25，格式错误 1，校验错误 2，设备不符 3，重复 4，过期 5，序号不连续 6")
        self.assertEqual(quest.xr_event("QphDk", "session=5 waiting for bonded DK"), "1.0 会话 5 等待已配对设备广播")
        self.assertEqual(quest.xr_event("QphDk", "session=6 DK mode acknowledged: master=true imu=true latency=0"),
                         "1.0 会话 6 已确认主设备，通知开，延迟档 0")
        self.assertIsNone(quest.xr_event("QphDk", stats + " SECRET"))
        self.assertIsNone(quest.xr_event("QPH-Swift", stats))
        self.assertIsNone(quest.xr_event("QphDk", "session=1 DK mode acknowledged: master=true imu=true latency=9"))

    def test_calibration_resolver_and_floor_component(self):
        mapping = ("Activity Resolver Table:\n  Non-Data Actions:\n"
                   "      com.pvr.swift.CALIBRATE:\n        0abc " + quest.CALIBRATION + " filter ff0\n"
                   "          Action: \"com.pvr.swift.CALIBRATE\"\nReceiver Resolver Table:\n")
        self.assertTrue(quest.calibration_registered(mapping))
        for bad in [mapping.replace("Activity", "Receiver", 1), mapping.replace("CALIBRATE:", "OTHER:"),
                    mapping.replace("com.pvr.swift/", "dev.qph.swiftapp/"),
                    mapping.replace("Activity filter", "ActivityOther filter"),
                    mapping.replace("0abc", "0abc private\n      other:\n        abc"), "Permission Denial"]:
            self.assertFalse(quest.calibration_registered(bad))
        for component in quest.SETTINGS_UI:
            self.assertIn("可解析", quest.floor_status(0, "private\n  " + component))
            self.assertIn("未能核实", quest.floor_status(0, component + "Other"))
            self.assertIn("未能核实", quest.floor_status(1, component))
            page = quest.tracker_page("  ACTIVITY " + component + " private\n")
            self.assertIn("地面条目与调整结果待目视确认", page)
        self.assertIn("无法解析", quest.floor_status(0, "No activity found"))

    def test_calibration_and_both_preview_pages(self):
        cal = "  ACTIVITY " + quest.CALIBRATION + " private\n"
        self.assertIn("VR 出图及校准结果待确认", quest.tracker_page(cal))
        self.assertIn("无法确认", quest.tracker_page(cal.replace("Activity ", "Activity2 ")))
        for name in ("SwiftActivity", "SwiftAvatarActivity"):
            top = window("swift_avatar_holder", "swift_adjust_floor", activity=name)
            self.assertIn("调整地面按钮可见", quest.tracker_page(top))
            self.assertNotIn("按钮可见", quest.tracker_page(top.replace(" V.ED", " G.ED", 1)))
            self.assertNotIn("按钮可见", quest.tracker_page(top.replace("swift_adjust_floor", "other")))
            self.assertIn("无法确认", quest.tracker_page(cal + top))
            self.assertNotIn("可见", quest.tracker_page(top + "    mResumed=false\n"))

    def test_only_new_anonymous_xr_events_of_one_uid(self):
        def record(tag, message, owner=10100, timestamp=8):
            payload = b'\x04' + tag.encode() + b'\0' + message.encode() + b'\0'
            return log.HEADER.pack(len(payload), 28, 10, 12, 1800000000, timestamp, 0, owner) + payload
        data = [record("QPH-Preview", label) for label in
                ("floor_item_requested", "headless 0", "head_floor 0", "grips 0", "floor_read 0",
                 "head_read 0", "grips_read 0", "unsupported XR_MND_headless", "session_failed -7",
                 "head_read 0 private", "head_read -1", "unsupported XR_private", "private")]
        data += [record("QPH-Cal", label) for label in ("activity", "stock_panel", "front_frame 0", "foot_frame 0")]
        data += [record("QPH-Preview", "head_read 0", 10101), record("QPH-Cal", "closed", timestamp=7),
                 record("other", "floor_read 0"), record("QPH-Cal", "head_read 0")]
        with patch.object(log, "read_chunks", return_value=data), patch.object(log.subprocess, "Popen") as popen, \
                patch.object(log.subprocess, "run") as run, contextlib.redirect_stdout(io.StringIO()) as result:
            run.side_effect = [Mock(stdout=value) for value in ("eureka", "34",
                               "package:com.pvr.swift uid:10100\npackage:dev.qph.swiftapp uid:10101",
                               "1800000000.000000007")]
            self.assertEqual(quest.observe("private", 1, quest.TRACKER, "Q3 追踪器", quest.xr_event), 0)
            self.assertEqual(popen.call_args.args[0][-3:], ["--uid=10100", "-T", "1800000000.000000007"])
        self.assertIn("共识别 13 条", result.getvalue())
        for token in ("请求系统地面", "采到双手", "接口已返回双手", "地面面板帧", "XR_MND_headless"):
            self.assertIn(token, result.getvalue())
        for token in ("private", "10100", "第 2 次", "校准成功", "页面结束"):
            self.assertNotIn(token, result.getvalue())

    def test_storage_in_active_package_and_current_user_only(self):
        raw = """Packages:
  Package [com.pvr.swift] (private):
    requested permissions:
      android.permission.WRITE_EXTERNAL_STORAGE
      android.permission.READ_EXTERNAL_STORAGE
    install permissions:
      android.permission.WRITE_EXTERNAL_STORAGE: granted=true
    User 0: private
      runtime permissions:
        android.permission.WRITE_EXTERNAL_STORAGE: granted=false, flags=[ USER_SET ]
        android.permission.READ_EXTERNAL_STORAGE: granted=true
    User 11: private
      runtime permissions:
        android.permission.WRITE_EXTERNAL_STORAGE: granted=true
  Package [dev.qph.swiftapp] (other):
    requested permissions:
      android.permission.READ_EXTERNAL_STORAGE
Hidden system packages:
  Package [com.pvr.swift] (old):
    requested permissions:
      android.permission.INTERNET
"""
        self.assertEqual(quest.storage_status(raw, "0"), "读取（已声明，已授权），写入（已声明，未授权）")
        self.assertEqual(quest.storage_status(raw, "11"), "读取（已声明，授权未知），写入（已声明，已授权）")
        self.assertEqual(quest.storage_status(raw, "").count("授权未知"), 2)
        self.assertEqual(quest.storage_status(raw, "0|11").count("授权未知"), 2)
        self.assertEqual(quest.storage_status(raw.replace("WRITE_EXTERNAL_STORAGE", "INTERNET", 1), "0"),
                         "读取（已声明，已授权），写入（未声明）")
        self.assertIn("未能核实", quest.storage_status(raw.replace("com.pvr.swift", "other"), "0"))
        self.assertIn("未能核实", quest.storage_status(raw + raw, "0"))
        self.assertIn("未能核实", quest.storage_status("Permission Denial", "0"))
        for flag in ("USER_FIXED", "SYSTEM_FIXED", "POLICY_FIXED"):
            fixed = raw.replace("USER_SET", "USER_SET|" + flag)
            self.assertIn("写入（已声明，未授权，拒绝状态已固定）", quest.storage_status(fixed, "0"))
            self.assertNotIn("已固定", quest.storage_status(fixed, "11"))

    def test_fit_authority_must_belong_to_the_port(self):
        mapping = ("ContentProvider Authorities:\n  [com.pvr.swift.fit]:\n"
                   "    Provider{abc com.pvr.swift/dev.qph.swift.SwiftFitProvider}\n")
        self.assertTrue(quest.fit_registered(mapping))
        self.assertFalse(quest.fit_registered(mapping.replace("swift.fit", "swift.foreign")))
        self.assertFalse(quest.fit_registered(mapping.replace("com.pvr.swift/", "dev.qph.swiftapp/")))
        self.assertFalse(quest.fit_registered(mapping.replace("SwiftFitProvider", "SwiftFitProvider2")))
        self.assertFalse(quest.fit_registered(mapping + mapping))
        self.assertFalse(quest.fit_registered("Permission Denial"))

    def test_height_dialog_without_personal_data(self):
        for name in ("SwiftActivity", "SwiftAvatarActivity"):
            top = window("swift_main_wear_mode", "reel_layout", "tv_sure", activity=name)
            self.assertEqual(quest.tracker_page(top), "正式版身高选择器")
            self.assertNotIn("身高", quest.tracker_page(top.replace("tv_sure", "hidden")))
            self.assertNotIn("身高", quest.tracker_page(top.replace("com.pvr.swift", "dev.qph.swiftapp")))

    def test_hidden_ancestor_does_not_count_as_a_page(self):
        for flag in ("I", "G"):
            header, _, controls = window("swift_system_update_content", "system_update_agree").partition("\n")
            top = (header + "\n  android.widget.FrameLayout{126f " + flag + ".ED.....}\n" +
                   controls + "  android.widget.FrameLayout{12af V.ED.....}\n" +
                   window("cover_title", "start_use_swift2").partition("\n")[2])
            self.assertIn("原版引导页", quest.tracker_page(top))
            self.assertEqual(quest.tracker_page(top.replace(flag + ".ED", "V.ED")), "系统升级提示")

    def test_system_permission_window_is_not_proof_of_tracker_storage_access(self):
        tracker = window("swift_main_wear_mode", activity="SwiftActivity")
        controller = "  ACTIVITY " + quest.PERMISSION_UI + " private\n    mResumed=true mStopped=false\n"
        full = controller.replace("/.", "/com.android.permissioncontroller.")
        for top in (controller, full, controller + tracker, tracker + full):
            page = quest.tracker_page(top)
            self.assertIn("系统权限请求窗口", page)
            for label in ("存储", "追踪器", "已授权", "private"):
                self.assertNotIn(label, page)
        stopped = controller.replace("mResumed=true", "mResumed=false")
        self.assertEqual(quest.tracker_page(stopped + tracker), "正式版主页")
        self.assertIn("无法确认", quest.tracker_page(tracker + "   mResumed=false mStopped=true\n"))
        self.assertIn("无法确认", quest.tracker_page(controller.replace("controller/", "controller.invalid/")))

    def test_pages_and_dialog(self):
        intro = window("cover_title", "start_use_swift2")
        wear = window("wear_mode_recyclerview", "confirm_button")
        update = window("swift_system_update_content", "system_update_agree", "start_use_swift2", "cover_title")
        self.assertIn("原版引导页", quest.tracker_page(intro))
        self.assertIn("原版引导页", quest.tracker_page(intro.replace("/com.pvr.swift.", "/.")))
        self.assertIn("佩戴模式", quest.tracker_page(wear))
        self.assertIn("正式版主页", quest.tracker_page(window("swift_main_wear_mode", activity="SwiftActivity")))
        self.assertEqual(quest.tracker_page(update), "系统升级提示")
        self.assertNotIn("引导页", quest.tracker_page(intro.replace(" V.ED", " G.ED")))
        self.assertNotIn("佩戴模式", quest.tracker_page(window("confirm_button")))
        self.assertIn("隐私页", quest.tracker_page(window(activity="privacy.PrivacyActivity")))

    def test_isolated(self):
        cover = window("cover_title", "start_use_swift2")
        other = window("swift_system_update_content", "system_update_agree", package="dev.qph.swiftapp")
        self.assertIn("无法确认", quest.tracker_page(other))
        self.assertIn("无法确认", quest.tracker_page(cover + cover))
        self.assertEqual(quest.tracker_page(cover + other), quest.tracker_page(cover))
        self.assertNotIn("private", quest.tracker_page(cover))

    def test_only_tracker_checked_and_no_launch(self):
        path = "/system/app/QPHTracker/QPHTracker.apk"
        allowed = {"get-state": "device", "shell getprop ro.product.device": "eureka",
                   "shell getprop ro.build.version.sdk": "34", "shell getprop ro.product.cpu.abi": "arm64-v8a",
                   "shell getprop sys.boot_completed": "1", "shell getprop ro.product.model": "Quest 3",
                   "shell getprop ro.build.version.incremental": "example", "shell magisk -v 2>/dev/null": "test",
                   "shell dumpsys battery": "level: 33\nscale: 100",
                   "shell " + quest.FLOOR_QUERY: quest.SETTINGS_UI[0],
                   "shell pm list features": "", "shell service list": "",
                   "shell pm list packages -u": "package:android\npackage:com.pvr.swift",
                   "shell pm path com.pvr.swift": "package:" + path, "shell sha256sum " + path: "match",
                   "shell am get-current-user": "0",
                   "shell cmd package resolve-activity --brief --user current "
                   "-a android.content.pm.action.REQUEST_PERMISSIONS": quest.PERMISSION_UI,
                   "shell dumpsys package com.pvr.swift": "private",
                   "shell dumpsys activity top": window("confirm_button", "wear_mode_recyclerview")}
        component = "com.pvr.swift/com.pvr.swift.MainActivity"
        allowed["shell cmd package resolve-activity --brief --user current -n " + component] = component

        def read(cmd, **kwargs):
            self.assertEqual(cmd[:3], ["adb", "-s", "test"])
            return subprocess.CompletedProcess(cmd, 0, allowed[" ".join(cmd[3:])])

        result = io.StringIO()
        with patch.object(quest.subprocess, "run", read), patch.object(quest, "load_hashes", return_value={path: "match"}):
            with contextlib.redirect_stdout(result):
                self.assertEqual(quest.check("test", "overlay.zip", tracker_ui=True), 0)
                data="/data/app/~~PRIVATE_==/com.pvr.swift-OTHER_==/base.apk"
                allowed["shell pm path com.pvr.swift"]="package:"+data
                allowed["shell sha256sum "+data]="match"
                self.assertEqual(quest.check("test","overlay.zip",tracker_ui=True),4)
                with contextlib.redirect_stdout(io.StringIO()) as stream:
                    self.assertEqual(quest.check("test","overlay.zip",tracker_ui=True,installed=True),0)
                    self.assertIn("用户区测试安装",stream.getvalue())
                    self.assertNotIn("PRIVATE_",stream.getvalue())
                    allowed["shell sha256sum "+data]="other"
                    self.assertEqual(quest.check("test","overlay.zip",tracker_ui=True,installed=True),5)
                allowed["shell pm path com.pvr.swift"]="package:"+path
                allowed["shell sha256sum " + path] = "old"
                del allowed["shell dumpsys activity top"]
                del allowed["shell dumpsys package com.pvr.swift"]
                del allowed["shell am get-current-user"]
                self.assertEqual(quest.check("test", "overlay.zip", tracker_ui=True), 5)
                allowed["shell dumpsys battery"] = "level: 0\nscale: 100"
                del allowed["shell pm list packages -u"]
                self.assertEqual(quest.check("test", xr_seconds=3), 8)
        self.assertEqual(result.getvalue().count("佩戴模式"), 1)
        self.assertEqual(result.getvalue().count("系统可解析权限申请组件"), 1)
        self.assertEqual(result.getvalue().count("系统可解析 Quest 设置组件"), 1)
        self.assertNotIn("private", result.getvalue())
