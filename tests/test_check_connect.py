"""Offline checks for tools/check_connect.py. No ADB device is used."""
import contextlib
import io
from pathlib import Path
import sys
import unittest
from unittest.mock import patch, Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools import check_connect as cc

TAG = 'StreamAssistant10:(a.java:123)'
UID = 10042
START = (1800000000, 123456789)


def record(msg, tag=TAG, uid=UID, ns=START[1] + 1, lid=0):
    payload = b'\x04' + tag.encode() + b'\0' + msg.encode() + b'\0'
    return cc.HEADER.pack(len(payload), 28, 10, 12, START[0], ns, lid, uid) + payload


class CheckConnectTest(unittest.TestCase):
    def test_dk_pose_poll_counts(self):
        msg='DK body reads=359 distinct=48'
        self.assertIn('新增姿态 48 帧',cc.event('QPH-XR',msg))
        self.assertIn('电脑接收待核对',cc.event('QPH-XR',msg))
        for bad in (msg+' device',msg.replace('=48','=360'),msg.replace('=359','=0'),
                    msg.replace('=48','=-1')):
            self.assertIsNone(cc.event('QPH-XR',bad))
        self.assertIsNone(cc.event('Q3Connect',msg))

    def test_dk_connection_count_is_separate(self):
        self.assertEqual(cc.event('Q3Connect','DK VR transport=0 fresh=0 connected=1'),
                         '1.0 已确认低延迟 0 路，最近半秒有有效传感器数据 0 路，实际 GATT 连接 1 只')
        self.assertEqual(cc.event('Q3Connect','DK VR transport=-2 fresh=0 connected=2'),
                         '1.0 全局追踪已关闭，实际 GATT 连接 2 只')
        for suffix in ('13','01','2 SECRET'):
            self.assertIsNone(cc.event('Q3Connect','DK VR transport=2 fresh=2 connected='+suffix))

    def test_dk_status(self):
        rows = ["requested", "transport=-3", "transport=-2 fresh=0", "transport=-1 fresh=0",
                "transport=1", "transport=2 fresh=2", "released", "disconnected", "unavailable",
                "transport=-4", "transport=0 fresh=1", "transport=1 fresh=2", "transport=2 fresh=2 SECRET"]
        records = [record("DK VR " + row, "Q3Connect") for row in rows]
        records += [record("DK VR requested", "QphDk"), record("DK VR requested", "Q3Connect", uid=UID+1)]
        self.assertEqual(list(cc.events(records, UID, START)), [
            "互联已发出 1.0 低延迟请求", "尚未选择 1.0", "1.0 全局追踪已关闭", "1.0 蓝牙或权限不可用",
            "1.0 已确认低延迟 1 路", "1.0 已确认低延迟 2 路，最近半秒有有效传感器数据 2 路",
            "互联已释放 1.0 会话", "1.0 服务连接中断", "1.0 会话不可用"])

    def test_touch_grip_stats(self):
        data = ['Touch grip action=0', 'Touch grip space 1=-7',
                'Touch grip 0: 120 tracked, lower=118 higher=1',
                'Touch grip 1: 120 tracked, lower=121 higher=0',
                'Touch grip 0: 120 tracked, lower=101 higher=20',
                'Touch grip space 0=0 SECRET', 'Touch grip 1: 120 tracked, lower=9 higher=5 SECRET']
        self.assertEqual(list(cc.events([record(s, 'QPH-XR') for s in data], UID, START)), [
            'Touch 握把动作返回码 0', 'Touch 握把空间 1 返回码 -7',
            '左手已采用握把位置 120 次，比射线原点低 118 次、高 1 次'])

    def test_color_and_product_only(self):
        product = 'Stream product profile PICO 4 Ultra'
        paired = 'video sRGB: paired draw, prior write='
        events = [record(product, 'Q3Connect'), record(paired + '1', 'QPH-XR'),
                  record(paired + '0', 'QPH-XR'), record(paired + '2', 'QPH-XR'),
                  record(product + ' SECRET', 'Q3Connect'), record(paired + '1 SECRET', 'QPH-XR'),
                  record(product, 'Q3Connect', uid=UID+1)]
        self.assertEqual(list(cc.events(events, UID, START)), [
            '互联读取串流产品名 PICO 4 Ultra', '双眼视频 sRGB 处理生效，原写入转换开关 1',
            '双眼视频 sRGB 处理生效，原写入转换开关 0'])

    def test_projection_counts(self):
        angles = 'vertical mrad: 809/904 810/903 -> 904'
        counts = 'stereo 360: restored=358 exact=300 earlier=85 later=8 origin_miss=1'
        self.assertEqual(list(cc.events([record(s, 'QPH-XR') for s in (angles, counts)], UID, START)), [
            '上下视角幅度（毫弧度）左 809/904，右 810/903，视频上下各 904',
            '360 次双目提交中恢复 358，原样匹配头姿 300，其中早于显示超过 14 毫秒 85，晚于显示超过 14 毫秒 8，来源未确认 1'])
        bad = [angles.replace('904', '1904'), angles.replace('809', '-809'), angles[:-1]+'3',
               counts.replace('358', '360'), counts.replace('300', '60'), counts.replace('85', '350'),
               counts.replace('300', '359'), angles+' SECRET', counts+' SECRET']
        self.assertFalse(list(cc.events([record(s, 'QPH-XR') for s in bad] +
                                        [record(counts, 'other'), record(angles, 'QPH-XR', UID+1)], UID, START)))

    def test_body_and_stereo(self):
        stages = ["Swift calibration callback", "Swift package visible", "Swift prompt resumed",
                  "Swift prompt confirmed", "Swift launch returned"]
        stream = [record(s, 'Q3Connect') for s in stages]
        stream += [record(f'{f} unavailable (-7)', 'QPH-XR') for f in cc.BODY_FUNCTIONS]
        stream += [record('stereo: floor and eyes restored', 'QPH-XR'),
                   record('stereo: no matching view', 'QPH-XR')]
        self.assertEqual(len(set(cc.BODY_FUNCTIONS)), 9)
        self.assertEqual(list(cc.events(stream, UID, START)), [
            '互联收到原生校准回调', '互联能找到 Q3 追踪器', '互联校准确认页进入前台',
            '本人确认校准跳转', '打开 Q3 追踪器的调用已返回，页面待核实',
            *[f'追踪接口 {f} 不可用，返回码 -7' for f in cc.BODY_FUNCTIONS],
            '已按视频头姿恢复双眼和地面参考系', '无同帧有效双眼信息，未改动'])
        self.assertEqual(list(cc.events([
            record('Swift prompt confirmed SECRET', 'Q3Connect'),
            record('Swift prompt confirmed', 'Q3Connect', uid=UID+1),
            record('xrGetSecretPICO unavailable (-7)', 'QPH-XR'),
            record('stereo: separate views SECRET', 'QPH-XR')], UID, START)), [])

    def test_stages(self):
        stream = b''.join(record(msg) for msg in [
            'onUpdateDeviceList : 1', 'OnDeviceConnectStateChanged : Connecting',
            'onConnectDeviceResponse ConnectToExternalDeviceResponse{DeviceConnectionWrapper{peerDeviceInfo=SECRET}'
            "stateType = Connected, result=PssResult{code=0, description='SECRET'}}",
            'egl created com.foo.EGLContext@SECRET', ' startDisplay res 0',
            'onStartDisplaysResponse success, SECRET', 'onUpdateSteamVRState Streaming',
        ])
        stream += record('PssAPi.startSteamVR returned 0', 'Q3Connect')
        stream += record('Starting StreamingGameActivity', 'Q3Connect')
        stream += record('xrCreateInstance=0, kept=4/7, added=1', 'QPH-XR')
        stream += record('xrCreateSession=0', 'QPH-XR')
        stream += record('xrEndFrame accepted first stereo projection (video content unverified)', 'QPH-XR')
        chunks = (stream[i:i + 7] for i in range(0, len(stream), 7))
        self.assertEqual(list(cc.events(chunks, UID, START)), [
            '候选设备数 1', '连接状态 Connecting', '连接响应 Connected，返回码 0', 'EGL 创建调用已返回',
            '桌面启动返回码 0', '桌面响应成功', 'SteamVR 状态 Streaming', 'SteamVR 请求返回码 0',
            '请求启动 VR 界面', 'xrCreateInstance 返回码 0', 'xrCreateSession 返回码 0',
            '首次双目投影已接受，画面待实测'])

    def test_real_time_stats_are_separate_and_redacted(self):
        prefix = 'SECRET TryToSendStatics: send streaming statics {enable_interpolated_frame: true '
        stream = 'video_stream_stats { frame_rate: 36 width: 1728 height: 1728 video_codec_type: kH265 } '
        stats = prefix + stream + stream.replace('36 ', '35 ') + 'gpu_device_type: "SECRET"}'
        events = [record(stats, 'PSS'), record('FPS=72/72,Prd=23 SECRET', 'VrApi'),
                  record('PostSessionStateChange:[pid: 1234] XR_SESSION_STATE_VISIBLE -> '
                         'XR_SESSION_STATE_FOCUSED', 'OpenXR_SessionImpl')]
        self.assertEqual(list(cc.events(events, UID, START)), [
            '两路视频统计 1728×1728 H.265，已启用插帧，源帧率 36/35', '头显应用帧率 72/72', 'VR 会话 FOCUSED'])
        invalid = [prefix + stream, prefix + 3 * stream, stats.replace('36 ', '-1 '),
                   stats.replace('36 ', '0 '), stats.replace('35 ', '9000 '),
                   stats.replace('1728 ', '1234 ', 1), stats.replace('35 ', '35.1 '),
                   stats.replace('width: 1728 ', 'width: 1728 width: 1728 ')]
        self.assertEqual(list(cc.events([record(m, 'PSS') for m in invalid] +
                                       [record(stats, 'PSS', uid=UID+1), record(stats, 'other')],
                                       UID, START)), [])

    def test_failures(self):
        data = [
            record('Access Denied To Find Device', 'native'),
            record('egl context is null.'), record(' startDisplay res -2'),
            record('onStartDisplaysResponse, reason code 4, displayId SECRET'),
            record('first xrEndFrame failure=-7, submitted layers=2', 'QPH-XR'),
            record('FATAL EXCEPTION: main SECRET', 'AndroidRuntime', lid=4),
            record('java.lang.NoClassDefFoundError: Failed resolution of: Landroid/os/IPowerAdvisor$Stub;',
                   'AndroidRuntime', lid=4),
            record('Fatal signal 11 (SIGSEGV) SECRET', 'libc', lid=4),
        ]
        self.assertEqual(list(cc.events(data, UID, START)), [
            '设备发现被拒绝', 'EGL 上下文为空', '桌面启动返回码 -2', '桌面响应原因码 4',
            '首次提交失败，返回码 -7', 'Java 崩溃', '缺少 PICO 电源服务类', '原生崩溃，信号 11'])

    def test_ignore_old_foreign_and_unknown(self):
        data = [
            record('FATAL EXCEPTION: main', 'AndroidRuntime', uid=UID + 1, lid=4),
            record('FATAL EXCEPTION: main', 'AndroidRuntime', ns=START[1] - 1),
            record('triggerConnect SECRET', ns=START[1]), record('triggerConnect SECRET', lid=3),
            record('startDisplay res 0', 'foo'), record('startDisplay res 1.2.3.4'),
            record('OnDeviceConnectStateChanged : SECRET'), record('unrelated'),
        ]
        self.assertEqual(list(cc.events(data, UID, START)), [])
        with self.assertRaises(ValueError):
            list(cc.events([b'invalid logcat stream SECRET' * 2], UID, START))

    def test_multiline_android_crash(self):
        crash = record('FATAL EXCEPTION: main\nProcess: SECRET\n'
                       'Caused by: java.lang.NoClassDefFoundError: Failed resolution of: '
                       'Landroid/os/IPowerAdvisor$Stub;\n\tat SECRET', 'AndroidRuntime', lid=4)
        self.assertEqual(list(cc.events([crash], UID, START)), ['Java 崩溃', '缺少 PICO 电源服务类'])

    @patch.object(cc.subprocess, 'Popen')
    @patch.object(cc.subprocess, 'run')
    def test_fail_closed(self, run, popen):
        for values in [['other'], ['eureka', '33'], ['eureka', '34', ''],
                       ['eureka', '34', f'package:{cc.PACKAGE} uid:{UID}\npackage:other uid:{UID}']]:
            run.side_effect = [Mock(stdout=x) for x in values]
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertNotEqual(cc.check('SECRET', 1), 0)
        popen.assert_not_called()

    @patch.object(cc, 'read_chunks', return_value=[record('triggerConnect SECRET')] * 2)
    @patch.object(cc.subprocess, 'Popen')
    @patch.object(cc.subprocess, 'run')
    def test_read_only_commands_and_redaction(self, run, popen, chunks):
        run.side_effect = [Mock(stdout=x) for x in [
            'eureka', '34', f'package:{cc.PACKAGE} uid:{UID}', '1800000000.123456789']]
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(cc.check('SECRET', 1), 0)
        self.assertNotIn('SECRET', output.getvalue())
        self.assertIn('本次第 2 次', output.getvalue())
        calls = [c.args[0] for c in run.call_args_list] + [popen.call_args.args[0]]
        self.assertTrue(all(c[:5] == ['adb', '-s', 'SECRET', 'shell', '-T'] for c in calls))
        self.assertEqual([c[5] for c in calls], ['getprop', 'getprop', 'cmd', 'date', 'logcat'])
        self.assertEqual(calls[-1][6:], ['-B', '-b', 'main', '-b', 'crash',
                                       f'--uid={UID}', '-T', '1800000000.123456789'])


if __name__ == '__main__':
    unittest.main()
