"""Replay the synthetic two-APK trace in the original win64 10.6.7 driver.

The SDK consumes the untouched wire message first. Compare the result at
the PC callback, at the simulated OpenVR host and with the Android input.
This is an optional local interoperability test, not a live SteamVR run.
"""
import math
from struct import pack, unpack, unpack_from

from dk_driver import Driver, ROLES, POSITION, ROTATION


def records(path):
    with path.open('rb') as stream:
        while header := stream.read(5):
            tag, n = unpack('<cI', header)
            assert n <= 16384
            data = stream.read(n)
            assert len(data) == n
            yield tag.decode(), data


def xyz(v):
    return v.x, v.y, v.z


def wxyz(v):
    return v.w, v.x, v.y, v.z


def compare_frame(event, pc, frame):
    assert len(frame) == 24*240 and len(pc) == 0xce8
    assert event.is_active and unpack_from('<q?', pc) == (event.timestamp_ns, True)
    for count, field in ((12, event.joint_locations), (976, event.joint_velocities),
                         (1752, event.joint_accelerations), (2528, event.posture_flags),
                         (2628, event.global_pose)):
        assert len(field) == 24 and unpack_from('<I', pc, count) == (24,)
    stamp, = unpack_from('<q', frame, 8)
    for i in range(24):
        base = i*240
        assert unpack_from('<i', frame, base) == (i,)
        loc = event.joint_locations[i]
        for offset, which, stride in ((8, loc.pose, 24+40*i), (72, event.global_pose[i], 2632+28*i)):
            ns, x, y, z, qx, qy, qz, qw = unpack_from('<q7d', frame, base+offset)
            assert stamp == ns
            # Windows ps_common::Quaternion is XYZW. The Android one is WXYZ.
            expected = pack('<7f', qx, qy, qz, qw, x, y, z)
            q = which.orientation
            assert pack('<7f', *xyz(q), q.w, *xyz(which.position)) == expected == pc[stride:stride+28]
        v, a = event.joint_velocities[i], event.joint_accelerations[i]
        for k, (off, vec) in enumerate(((992, v.linear_velocity), (1768, a.linear_acceleration),
                                        (1004, v.angular_velocity), (1780, a.angular_acceleration))):
            at = off+32*i
            expected = pack('<3f', *unpack_from('<3d', frame, base+136+24*k))
            assert pack('<3f', *xyz(vec)) == expected == pc[at:at+12]
        assert pack('<I', event.posture_flags[i]) == frame[base+232:base+236] == pc[2532+4*i:2536+4*i]
    return stamp


def check_poses(poses, event, enabled):
    assert set(poses) == set(enabled)
    out = {}
    for idx, buf in poses.items():
        # OpenVR DriverPose_t. Running_OK, valid, connected.
        assert unpack_from('<i?', buf, 272) == (200, True) and buf[279] == 1
        pos = unpack_from('<3d', buf, 120)
        rot = unpack_from('<4d', buf, 192)
        assert pos == xyz(event.joint_locations[POSITION[idx]].pose.position), ROLES[idx]
        assert rot == wxyz(event.joint_locations[ROTATION[idx]].pose.orientation), ROLES[idx]
        assert all(math.isfinite(x) for x in pos) and abs(sum(x*x for x in rot)-1) < .001
        out[idx] = (*pos, *rot)
    return out


def movements(history, hz, route):
    def span(lo, hi, part, axis=1):
        values = [pose[part][axis] for t, pose in history if lo < t < hi]
        assert len(values) > hz*1.5 and all(math.isfinite(y) for y in values)
        return max(values)-min(values)

    def centre(lo, hi, part, axis):
        values = [pose[part][axis] for t, pose in history if lo < t < hi]
        assert len(values) >= 2
        return (max(values)+min(values))/2

    if route == 'travel':
        for start in (2, 5, 8):
            jumps = [span(start, start+3, k) for k in (6, 7)]
            print(f'Driver jump {start}s: feet y={jumps[0]:.3f}/{jumps[1]:.3f} m')
            assert min(jumps) > .13
        for k in (6, 7):
            z = centre(.5, 2, k, 2)-centre(37, 40, k, 2)
            y = abs(centre(.5, 2, k, 1)-centre(37, 40, k, 1))
            print(f'Driver {ROLES[k]}: advance {z:.3f} m, stop height change {y:.3f} m')
            assert abs(z-8.74) < .40 and y < .085 and span(11, 35, k) < .20
        return

    for side, begin in enumerate((.45, 5.45)):
        end = begin+3.55
        foot = [span(begin, end, k) for k in (6, 7)]
        knee = [span(begin, end, k) for k in (3, 4)]
        print(f'Driver {ROLES[6+side]}: feet y={foot[0]:.3f}/{foot[1]:.3f} m, '
              f'knees y={knee[0]:.3f}/{knee[1]:.3f} m', flush=True)
        assert foot[side] > max(.05, 1.3*foot[1-side])
        assert knee[side] > max(.02, 1.2*knee[1-side])
    wrists = [span(10.5, 14.5, k) for k in (12, 13)]
    waist = span(15.5, 19.5, 0)
    still = [span(15.5, 25.5, k) for k in (6, 7)]
    print(f'Driver wrists y={wrists[0]:.3f}/{wrists[1]:.3f} m, waist y={waist:.3f} m, '
          f'stationary IMUs feet y={still[0]:.3f}/{still[1]:.3f} m', flush=True)
    assert .25 < wrists[0] < .35 and .15 < wrists[1] < .25 and waist > .07
    for name, start, end, dy, dxz in (('hands', 10.5, 14.5, .035, .035),
                                      ('overreach', 15.5, 25.5, .22, .13),
                                      ('turn', 27, 33, .055, .045),
                                      ('squat', 34, 40.8, .060, .050)):
        vertical = [span(start, end, k) for k in (6, 7)]
        slide = max(math.hypot(span(start, end, k, 0), span(start, end, k, 2)) for k in (6, 7))
        print(f'Driver {name}: feet y={vertical[0]:.4f}/{vertical[1]:.4f} m, xz diagonal={slide:.4f} m')
        assert max(vertical) < dy and slide < dxz, name
    assert span(34, 40.8, 0) > .17
    for side, start in enumerate((41, 43)):
        k = 6+side
        lift = span(start, start+2, k)
        lateral = span(start, start+2, k, 0)
        rest = centre(10.5, 14.5, k, 1)
        assert abs(centre(26.3, 27, k, 1)-rest) < .06
        landing = abs(centre(45.6, 46, k, 1)-rest)
        print(f'Driver {ROLES[k]}: second lift {lift:.4f} m, landing height change {landing:.4f} m')
        assert landing < .085 and lift > .04 and lateral > max(.15, 2*span(start, start+2, 7-side, 0))


def configuration_and_timeout(d, first, other):
    # Fresh driver instance. No enabled role should be manufactured by a
    # body event. Then register just the waist and feet through the SDK.
    active = (0, 6, 7)
    d.select(())
    assert not d.process('J', first) and not d.registered
    d.select(active)
    first_pose = check_poses(d.process('J', first), d.joints.FromString(first), active)
    assert set(d.registered) == set(active)
    d.advance(100_000_000)
    check_poses(d.process('J', first), d.joints.FromString(first), active)
    # Normal state delivery stops further valid Android messages. The
    # 10.6.7 receiver checks for silence separately on a 2 s timer.
    assert not d.process('S', b'') and d.updates == [(False, 0, ())]
    timers = d.advance(8_000_000_000)
    assert [t for t, _ in timers] == [n*2_000_000_000 for n in (1, 2, 3, 4)]
    assert not timers[0][1]
    for n, (_, poses) in enumerate(timers[1:]):
        assert set(poses) == set(active)
        for buf in poses.values():
            assert buf[279] == int(n < 2)
            if n < 2:
                assert unpack_from('<d', buf, 128) == (20.,)
    # Replay a *different* original event. No second registration, no
    # timeout pose and no cached previous foot locations are acceptable.
    state = d.state(calibrate_flag=True, connected_tracker_id=[1, 2])
    assert not d.process('S', state.SerializeToString())
    assert d.updates[-1] == (True, 0, (1, 2))
    fresh = check_poses(d.process('J', other), d.joints.FromString(other), active)
    assert fresh != first_pose and set(d.registered) == set(active)
    print('PASS 10.6.7 PC config: none -> waist/feet, two timeout heights, offline and recovery')


def verify(directory, path, hz, route):
    d = Driver(directory)
    roles = range(len(ROLES))
    d.select(roles)
    incoming = link = None
    first = other = None
    poll = start = previous = previous_wire = 0
    active = opened = closed = finished = False
    counts = states = polls = 0
    history = []
    for code, wire in records(path):
        assert not finished
        if code == 'T':
            assert not poll
            poll, = unpack('<q', wire)
            assert poll > 0
            assert not any(poses for _, poses in d.advance(poll))
        elif code == 'S':
            assert poll and link is None and incoming is None
            assert not d.process('S', wire)
            states += 1
            assert len(d.updates) == states
            update = d.state.FromString(wire)
            link = d.updates[-1]
            assert link == (update.calibrate_flag, update.motion_tracker_mode,
                            tuple(update.connected_tracker_id))
        elif code == 'L':
            assert link is not None and link[0] == bool(wire[0])
            assert len(wire) == 2+wire[1] and link[2] == tuple(wire[2:])
            active = link[0]
            assert not active or link[2] == (1, 2)
            link = None
        elif code == 'A':
            assert not poll and not opened
            opened = True
            start, = unpack('<q', wire)
        elif code == 'B':
            assert not wire and not poll and opened and not closed
            closed = True
        elif code == 'J':
            assert poll and active and incoming is None and link is None
            poses = d.process('J', wire)
            incoming = d.joints.FromString(wire)
            assert incoming.timestamp_ns > previous_wire
            previous_wire = incoming.timestamp_ns
            current = check_poses(poses, incoming, roles)
            if first is None:
                first = wire
            if opened and not closed:
                other = wire
            counts += 1
        elif code in ('N', 'F'):
            assert poll and link is None and active == (incoming is not None) == (code == 'F')
            if code == 'F':
                stamp = compare_frame(incoming, d.native, wire)
                assert previous <= stamp <= poll+1_000_000 and poll-stamp < 250_000_000
                if opened and not closed and stamp != previous:
                    history.append(((stamp-start)*1e-9, current))
                previous = stamp
                incoming = None
            else:
                assert not wire
            if opened and not closed:
                polls += 1
            poll = 0
        else:
            assert code == 'Q' and not poll and closed and not active
            assert incoming is None and link is None and (states, counts) == unpack('<II', wire)
            finished = True
    seconds = 40 if route == 'travel' else 46
    assert finished and states >= 10 and polls == seconds*72
    assert len(history) >= seconds*hz*.55 and len(history) < counts
    assert d.updates[-1] == (False, 0, ()) and set(d.registered) == set(roles)
    if route in ('window','sw097'):
        assert (False, 0, (2,)) in d.updates
    movements(history, hz, route)
    configuration_and_timeout(Driver(directory), first, other)
    print(f'PASS DK PC {route} {hz}Hz: {states} states, {counts} messages, {counts*14} pose callbacks, '
          f'{len(history)} distinct motion samples, 24 joints, 14 OpenVR roles (simulated host)', flush=True)
