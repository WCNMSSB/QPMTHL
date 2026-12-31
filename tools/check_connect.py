#!/usr/bin/env python3
"""只读观察 Quest 3 互联。看到监听提示后，在原界面连接电脑并进入 SteamVR。

仅统计本次窗口内互联独占 UID 的已知日志，不清空缓冲区，不保存日志。
列表数量不证明授权，返回码与投影提交不证明画面、输入、音频或追踪正常。
"""
import argparse
from collections import Counter
import os
import re
import select
import struct
import subprocess
import time

PACKAGE = 'com.picovr.picostreamassistant'
# Android 14 logger_entry v4. Read the real UID and timestamp, not a printable tag or PID.
HEADER = struct.Struct('<HHiiIIII')
CODE = r'(-?[0-9]{1,10})'
STATES = r'(Undefined|Idle|Connecting|Connected|DisConnecting)'
BODY_FUNCTIONS = (
    'xrGetBodyTrackerBatteryPICO', 'xrGetBodyTrackerCalibStatePICO',
    'xrGetBodyTrackerConnectStatePICO', 'xrGetBodyTrackerPosePICO',
    'xrGetBodyTrackingStateBD', 'xrGetMotionTrackerModeBD', 'xrGetMotionTrackerTypeBD',
    'xrSetBodyTrackerModePICO', 'xrSetBodyTrackingAlgParamPICO',
)
APP_EVENTS = (
    (r'onUpdateDeviceList : ([0-9]{1,5})$', '候选设备数 {}'),
    (r'OnDeviceConnectStateChanged : ' + STATES + '$', '连接状态 {}'),
    (r'triggerConnect ', '发起连接'),
    (r'onConnectDeviceResponse ConnectToExternalDeviceResponse\{.*stateType = ' + STATES
     + r', result=PssResult\{code=' + CODE + ',', '连接响应 {}，返回码 {}'),
    (r'onDisconnectDeviceResponse ', '断开响应'),
    (r'Transport error!', '传输错误'),
    (r'handleStartDisplayActivity failed', '桌面启动失败，未连接'),
    (r'egl context is null\.|egl created null$', 'EGL 上下文为空'),
    (r'egl created .+', 'EGL 创建调用已返回'),
    (r'handleEglContextChanged startDisplay', 'EGL 变化后请求桌面'),
    (r'startDisplay res ' + CODE + '$', '桌面启动返回码 {}'),
    (r'onStartDisplaysResponse, reason code ' + CODE + ',', '桌面响应原因码 {}'),
    (r'onStartDisplaysResponse (?:error|display is null)', '桌面响应异常'),
    (r'onStartDisplaysResponse success,', '桌面响应成功'),
    (r'triggerStartSteamVR in wrong state ', '当前状态无法启动 SteamVR'),
    (r'onUpdateSteamVRState (Undefined|Installed|Connected|Streaming|Connecting|PrepareStreaming|Stopping)$',
     'SteamVR 状态 {}'),
)
RULES = {
    'Q3Connect': (
        (r'DK VR requested$', '互联已发出 1.0 低延迟请求'),
        (r'DK VR unavailable$', '1.0 会话不可用'),
        (r'DK state bridge unavailable$', '1.0 原生状态桥不可用'),
        (r'DK head bridge unavailable$', '1.0 校准头姿接口不可用'),
        (r'DK motion bridge unavailable$', '1.0 头手历史接口不可用'),
        (r'DK joint bridge unavailable$', '1.0 关节接口不可用'),
        (r'DK VR disconnected$', '1.0 服务连接中断'),
        (r'DK VR released$', '互联已释放 1.0 会话'),
        (r'Stream product profile PICO 4 Ultra$', '互联读取串流产品名 PICO 4 Ultra'),
        (r'PssAPi\.startSteamVR returned ' + CODE + '$', 'SteamVR 请求返回码 {}'),
        (r'Starting StreamingGameActivity$', '请求启动 VR 界面'),
        (r'Swift calibration callback$', '互联收到原生校准回调'),
        (r'Swift package visible$', '互联能找到 Q3 追踪器'),
        (r'Swift package missing$', '互联未找到 Q3 追踪器'),
        (r'Swift prompt resumed$', '互联校准确认页进入前台'),
        (r'Swift prompt cancelled$', '本人取消校准跳转'),
        (r'Swift prompt confirmed$', '本人确认校准跳转'),
        (r'Swift calibration launch$', '原版分支请求打开追踪器'),
        (r'Swift prompt unavailable$', '互联校准确认页无法启动'),
        (r'Swift launch returned$', '打开 Q3 追踪器的调用已返回，页面待核实'),
        (r'Swift is unavailable$', '无法打开 Q3 追踪器'),
    ),
    'QPH-XR': (
        (r'Touch grip action=' + CODE + '$', 'Touch 握把动作返回码 {}'),
        (r'Touch grip space ([01])=' + CODE + '$', 'Touch 握把空间 {} 返回码 {}'),
        (r'video sRGB: paired draw, prior write=([01])$', '双眼视频 sRGB 处理生效，原写入转换开关 {}'),
        (r'Khronos loader unavailable|loader opened, xrGetInstanceProcAddr=missing|missing xr',
         'OpenXR 加载失败'),
        (r'(xrInitializeLoaderKHR|xrCreateInstance|xrCreateSession)=' + CODE + r'(?:,|$)', '{} 返回码 {}'),
        (r'xrCreateSwapchain .*result=' + CODE + '$', '交换链返回码 {}'),
        (r'.* -> Touch, submitted=\d+/\d+, result=' + CODE + '$', 'Touch 绑定返回码 {}'),
        (r'first xrEndFrame failure=' + CODE + ',', '首次提交失败，返回码 {}'),
        (r'xrEndFrame accepted first stereo projection', '首次双目投影已接受，画面待实测'),
        (r'(' + '|'.join(BODY_FUNCTIONS) + r') unavailable \(' + CODE + r'\)$',
         '追踪接口 {} 不可用，返回码 {}'),
        (r'stereo: floor and eyes restored$', '已按视频头姿恢复双眼和地面参考系'),
        (r'stereo: separate views$', '原始提交已有分眼姿态，未改动'),
        (r'stereo: no matching view$', '无同帧有效双眼信息，未改动'),
        (r'stereo: unconfirmed origin$', '无法核实头姿来源，未改动'),
        (r'stereo: invalid projection$', '双眼参数未匹配，未改动'),
    ),
    'OpenXR_SessionImpl': (
        (r'PostSessionStateChange:\[pid:\s*\d+\] XR_SESSION_STATE_[A-Z_]+ -> XR_SESSION_STATE_'
         r'(FOCUSED|VISIBLE|SYNCHRONIZED|STOPPING|READY|IDLE|EXITING|LOSS_PENDING)$', 'VR 会话 {}'),
    ),
    'VrApi': (
        (r'FPS=([0-9]{1,3})/([0-9]{1,3})(?:[ ,]|$)', '头显应用帧率 {}/{}'),
    ),
    'AndroidRuntime': (
        (r'FATAL EXCEPTION:', 'Java 崩溃'),
        (r'(?:Caused by: )?java\.lang\.NoClassDefFoundError: .*Landroid/os/IPowerAdvisor',
         '缺少 PICO 电源服务类'),
    ),
    'libc': ((r'Fatal signal (\d{1,3}) ', '原生崩溃，信号 {}'),),
}


def video_stats(message):
    """Discard timestamps, GPU names, handles, endpoints and all other peer data."""
    prefix = 'TryToSendStatics: send streaming statics {'
    if message.count(prefix) != 1:
        return
    stats = message.partition(prefix)[2]
    streams = re.findall(r'\bvideo_stream_stats \{([^{}]*)\}', stats)
    if len(streams) != 2 or stats.count('video_stream_stats') != 2:
        return
    def number(rec, key, max_value):
        values = re.findall(r'(?:^|\s)' + key + r':\s+([0-9]{1,6})(?=\s|$)', rec)
        if len(values) == 1 and 0 < int(values[0]) <= max_value:
            return int(values[0])
    frames = [number(rec, 'frame_rate', 480) for rec in streams]
    dimensions = [(number(rec, 'width', 16384), number(rec, 'height', 16384)) for rec in streams]
    if not all(frames) or not all(dimensions[0]) or dimensions[0] != dimensions[1]:
        return
    w, h = dimensions[0]
    details = ''
    if all(re.search(r'\bvideo_codec_type: kH265(?=\s|$)', rec) for rec in streams):
        details += ' H.265'
    if re.search(r'\benable_interpolated_frame: true(?=\s|$)', stats.partition('video_stream_stats')[0]):
        details += '，已启用插帧'
    return f'两路视频统计 {w}×{h}{details}，源帧率 {frames[0]}/{frames[1]}'


def projection_stats(message):
    """Only fixed-format camera angles and aggregate counts, never individual head samples."""
    m = re.fullmatch(r'vertical mrad: ([0-9]{1,4})/([0-9]{1,4}) ([0-9]{1,4})/([0-9]{1,4}) -> ([0-9]{1,4})', message)
    if m:
        up_l, down_l, up_r, down_r, half = map(int, m.groups())
        if min(up_l, down_l, up_r, down_r) > 0 and max(up_l, down_l, up_r, down_r) == half <= 1571:
            return (f'上下视角幅度（毫弧度）左 {up_l}/{down_l}，右 {up_r}/{down_r}，'
                    f'视频上下各 {half}')
    m = re.fullmatch(r'stereo 360: restored=([0-9]{1,3}) exact=([0-9]{1,3}) earlier=([0-9]{1,3}) '
                     r'later=([0-9]{1,3}) origin_miss=([0-9]{1,3})', message)
    if m:
        restored, exact, earlier, later, miss = map(int, m.groups())
        if earlier + later <= exact <= restored and restored + miss <= 360:
            return (f'360 次双目提交中恢复 {restored}，原样匹配头姿 {exact}，其中早于显示超过 14 毫秒 '
                    f'{earlier}，晚于显示超过 14 毫秒 {later}，来源未确认 {miss}')


def event(tag, message):
    if tag == 'QPH-XR' and message.startswith('DK body '):
        m = re.fullmatch(r'DK body reads=([1-9][0-9]{0,8}) distinct=([0-9]{1,9})', message)
        if m and int(m[2])<=int(m[1]):
            return f'互联读取 1.0 的 24 关节 {m[1]} 次，新增姿态 {m[2]} 帧。电脑接收待核对'
        return
    if tag == 'Q3Connect' and message.startswith('DK VR transport='):
        m = re.fullmatch(r'DK VR transport=(-[123]|[012])(?: fresh=([012]))?'
                         r'(?: connected=(0|[1-9]|1[012]))?', message)
        if not m:
            return
        state, samples = int(m[1]), m[2]
        if samples is not None and int(samples) > max(0, state):
            return
        if state < 0:
            result = {-3: '尚未选择 1.0', -2: '1.0 全局追踪已关闭', -1: '1.0 蓝牙或权限不可用'}[state]
        else:
            result = f'1.0 已确认低延迟 {state} 路'
            if samples is not None:
                result += f'，最近半秒有有效传感器数据 {samples} 路'
        if m[3] is not None:
            result += f'，实际 GATT 连接 {m[3]} 只'
        return result
    if tag == 'PSS':
        return video_stats(message)
    if tag == 'QPH-XR' and message.startswith(('vertical mrad:', 'stereo 360:')):
        return projection_stats(message)
    if tag == 'QPH-XR' and message.startswith('Touch grip '):
        grip = re.fullmatch(r'Touch grip ([01]): 120 tracked, lower=(\d{1,3}) higher=(\d{1,3})', message)
        if grip:
            hand, lower, higher = map(int, grip.groups())
            if lower + higher <= 120:
                label = ('左手', '右手')[hand]
                return f'{label}已采用握把位置 120 次，比射线原点低 {lower} 次、高 {higher} 次'
            return
    # w2.j.f generates StreamAssistant10:(Class.java:line) with an optional suffix.
    rules = APP_EVENTS if tag.startswith('StreamAssistant10:(') else RULES.get(tag, ())
    for pattern, label in rules:
        match = re.match(pattern, message.strip())
        if match:
            return label.format(*match.groups())
    if 'Access Denied To Find Device' in message:
        return '设备发现被拒绝'


def events(chunks, uid, since, decode=event):
    """Decode length-delimited records even when ADB splits the header or payload."""
    buffer = bytearray()
    for chunk in chunks:
        buffer.extend(chunk)
        while len(buffer) >= HEADER.size:
            size, header, _, _, sec, ns, lid, owner = HEADER.unpack_from(buffer)
            if header != HEADER.size or not 3 <= size <= 5120:
                raise ValueError
            if len(buffer) < header + size:
                break
            payload = buffer[header:header + size]
            del buffer[:header + size]
            if owner != uid or lid not in (0, 4) or (sec, ns) <= since:
                continue
            tag, sep, msg = payload[1:].partition(b'\0')
            if sep:
                tag = tag.decode(errors='replace')
                message = msg.rstrip(b'\0').decode(errors='replace')
                # A single crash record can contain both FATAL EXCEPTION and its cause.
                for line in message.splitlines() if tag == 'AndroidRuntime' else [message]:
                    item = decode(tag, line)
                    if item:
                        yield item


def read_chunks(stream, seconds):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if not select.select([stream], [], [], max(0, end - time.monotonic()))[0]:
            return
        data = os.read(stream.fileno(), 65536)
        if not data:
            raise OSError
        yield data


def check(serial, seconds):
    return observe(serial, seconds, PACKAGE, '互联', event)


def observe(serial, seconds, package, label, decode):
    """Stream only a verified package's new events through a fixed decoder."""
    adb = ['adb', '-s', serial, 'shell', '-T']

    def query(*args):
        return subprocess.run(adb + list(args), timeout=12, check=True,
                              capture_output=True, text=True).stdout.strip()

    if (not serial.strip() or query('getprop', 'ro.product.device') != 'eureka'
            or query('getprop', 'ro.build.version.sdk') != '34'):
        print('请指定已授权的 Quest 3，要求 eureka 和 API 34。')
        return 2

    packages = query('cmd', 'package', 'list', 'packages', '-U', '--user', 'current')
    entries = re.findall(r'^package:(\S+)\s+uid:(\d+)$', packages, re.M)
    owners = [u for name, u in entries if name == package]
    if len(owners) != 1 or sum(u == owners[0] for _, u in entries) != 1:
        print(f'无法确认{label}具有独立的应用身份，未读取日志。')
        return 3
    uid = owners[0]
    stamp = query('date', '+%s.%N')
    if not re.fullmatch(r'\d{10}\.\d{9}', stamp):
        raise ValueError
    since = tuple(map(int, stamp.split('.')))
    command = adb + ['logcat', '-B', '-b', 'main', '-b', 'crash', '--uid=' + uid, '-T', stamp]
    counts = Counter()
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as reader:
        try:
            print(f'监听已开始，请在{label}原界面操作。Ctrl+C 可提前结束。', flush=True)
            for item in events(read_chunks(reader.stdout, seconds), int(uid), since, decode):
                counts[item] += 1
                print(f'{item}（本次第 {counts[item]} 次）', flush=True)
        except KeyboardInterrupt:
            pass
        finally:
            reader.terminate()  # Only our local adb client. No device process management.
    print(f'共识别 {sum(counts.values())} 条事件。无日志不能判定失败，提交成功也不能证明实际出图。')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('serial', help='已授权的 ADB 设备')
    parser.add_argument('--seconds', type=int, default=120, help='监听秒数，默认 120')
    args = parser.parse_args()
    if args.seconds <= 0:
        parser.error('监听秒数应为正整数')
    try:
        return check(args.serial, args.seconds)
    except (OSError, ValueError, subprocess.SubprocessError):
        print('无法读取设备或日志流已中断，请核对 ADB 和系统日志支持。')
        return 4


if __name__ == '__main__':
    raise SystemExit(main())
