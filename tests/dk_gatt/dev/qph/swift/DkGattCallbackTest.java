package dev.qph.swift;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import java.util.HashSet;
import java.util.Set;

/** Host-only callbacks against the production DkGatt compiled with android.jar. */
public final class DkGattCallbackTest implements DkGatt.Listener {
    private final DkGatt dk = new DkGatt(new Context(), this);
    private final BluetoothDevice first = new BluetoothDevice("01:02:03:04:05:06");
    private final BluetoothDevice second = new BluetoothDevice("02:02:03:04:05:06");
    private final Set<BluetoothDevice> connected = new HashSet<>();
    private int connects, disconnects, packets, calibrations;
    private boolean checkingFrames, expectInvalid;
    private int presses;
    @Override public void shortPress(BluetoothDevice device) {
        assert device==first && connected.contains(device);
        ++presses;
    }

    @Override public void calibration(BluetoothDevice device, byte[] bytes) {
        assert expectInvalid ? bytes==null : bytes.length==144;
        if (!expectInvalid && device.gatt.sw097) {
            assert DkFactory.emptyTail(DkFactory.decode(bytes,true));
            assert DkFactory.decode(bytes)==null;
        }
        calibrations++;
    }
    @Override public void imu(BluetoothDevice device, byte[] bytes) {
        assert connected.contains(device);
        if (checkingFrames) {
            assert packets < 2 && java.util.Arrays.equals(bytes, packets==0 ? DkImuTest.first() : DkImuTest.second());
        } else assert java.util.Arrays.equals(bytes, new byte[]{4, 3, 2, 1})
                || java.util.Arrays.equals(bytes, new byte[]{4, 2});
        packets++;
    }
    @Override public void info(BluetoothDevice device, String name, String model, String serial,
            String firmware, String hardware, int battery) {
        assert name.equals("Pico Swift") && battery == 64;
    }
    @Override public void state(BluetoothDevice device, boolean ready) {
        if (ready) {
            assert connected.add(device) : "duplicate ready callback";
            connects++;
        } else {
            connected.remove(device);
            disconnects++;
        }
    }

    private BluetoothGatt connect(BluetoothDevice device, int id) {
        if (!dk.connect(device, id)) throw new AssertionError("expected a GATT connection");
        return device.gatt;
    }

    private void dualTracker() {
        first.state = BluetoothDevice.BOND_NONE;
        assert !dk.connect(first, 1);
        first.state = BluetoothDevice.BOND_BONDED;
        BluetoothGatt a = connect(first, 1);
        assert !dk.connect(second, 1);
        BluetoothGatt b = connect(second, 2);

        // The second connection finishes first, so it should become master.
        b.setup();
        b.respond(3, 1);
        b.respond(11, 99);
        assert b.priority == 0 && connects == 0;
        b.respond(2, 0);
        b.live();
        assert connected.contains(second) && connects == 1 && packets == 0;
        a.setup();
        a.respond(3, 0);
        a.respond(11, 99);
        a.respond(2, 0);
        assert connects == 2 && calibrations == 2;
        Handler.expectIdle();

        // Lose the master while the other device is still changing mode.
        dk.setNotifications(true);
        b.respond(11, 7);
        b.respond(2, 1);
        b.live();
        assert packets == 1;
        b.drop(133);
        assert b.closed == 1 && disconnects == 1;
        a.respond(11, 7);
        a.respond(2, 1);
        a.respond(3, 1);
        a.respond(11, 7);
        a.respond(2, 1);
        assert connects == 2 && a.priority == 1;
        a.live();
        b.live();
        assert packets == 2;

        // A late callback on the old GATT must not tear down or feed a new link.
        BluetoothGatt rebound = connect(second, 2);
        rebound.setup();
        rebound.respond(3, 0);
        rebound.respond(11, 7);
        rebound.respond(2, 1);
        b.drop(0);
        b.live();
        assert rebound.closed == 0 && b.closed == 1 && connects == 3 && disconnects == 1;
        assert calibrations == 3 && packets == 2;
        rebound.live();
        assert packets == 3;

        dk.setNotifications(false);
        for (BluetoothGatt link : new BluetoothGatt[]{a, rebound}) {
            link.respond(11, 99);
            link.respond(2, 0);
            link.live();
            assert link.priority == 0 && packets == 3;
        }
        int writes = a.writes + rebound.writes;
        dk.disconnectAll();
        assert writes == a.writes + rebound.writes : "unexpected promotion during shutdown";
        assert rebound.closed == 1 && a.closed == 1 && disconnects == 3 && connected.isEmpty();
        Handler.expectIdle();
    }

    private void bodyMode() {
        BluetoothGatt a = connect(first, 1);
        a.setup();
        a.respond(3, 1);
        a.respond(11, 99);
        a.respond(2, 0);
        dk.setVr(true);
        assert !dk.setCalibrating(true);
        BluetoothGatt b = connect(second, 2);
        b.setup();
        b.respond(3, 0);
        b.respond(11, 99);
        b.respond(2, 0);
        Handler.expectIdle(); // VR alone never switches on global tracking.
        assert dk.setCalibrating(true);
        a.respond(11, 0);
        a.respond(2, 1);
        b.respond(11, 0);
        // Cancel while the second ATT request is outstanding.
        assert dk.setCalibrating(false);
        b.respond(2, 1);
        for (BluetoothGatt link : new BluetoothGatt[]{a,b}) {
            link.respond(11, 99);
            link.respond(2, 0);
            link.live();
        }
        assert packets == 0;
        Handler.expectIdle();
        dk.setNotifications(true);
        for (BluetoothGatt link : new BluetoothGatt[]{a,b}) {
            link.respond(11, 0);
            assert link.priority == 1;
            link.respond(2, 1);
            link.live();
        }
        assert packets == 2;
        dk.setVr(false);
        for (BluetoothGatt link : new BluetoothGatt[]{a,b}) {
            link.respond(11, 7);
            link.respond(2, 1);
        }
        dk.setVr(true);
        for (BluetoothGatt link : new BluetoothGatt[]{a,b}) {
            link.respond(11, 0);
            link.respond(2, 1);
        }
        b.drop(133); // Losing the slave must also remove fast mode.
        a.respond(11, 7);
        a.respond(2, 1);
        b = connect(second, 2);
        b.setup();
        b.respond(3, 0);
        b.respond(11, 7);
        b.respond(2, 1);
        for (BluetoothGatt link : new BluetoothGatt[]{a,b}) {
            link.respond(11, 0);
            link.respond(2, 1);
        }
        a.drop(133);
        b.respond(3, 1);
        b.respond(11, 7);
        b.respond(2, 1);
        dk.disconnectAll();
        Handler.expectIdle();
    }

    private void failures() {
        BluetoothGatt malformed = connect(first, 1);
        malformed.begin();
        malformed.receive((byte) 0xbb, (byte) 5);
        assert malformed.closed == 1 && disconnects == 1;
        Handler.expectIdle();

        BluetoothGatt rejected = connect(first, 1);
        rejected.setup();
        rejected.receive((byte) 0xbb, (byte) 3, (byte) 0);
        assert rejected.closed == 1 && disconnects == 2;
        Handler.expectIdle();

        BluetoothGatt small = connect(first, 1);
        small.negotiate(149, 0);
        assert small.closed == 1 && disconnects == 3;
        Handler.expectIdle();
        BluetoothGatt failed = connect(first, 1);
        failed.negotiate(517, 1);
        assert failed.closed == 1 && disconnects == 4;
        Handler.expectIdle();

        BluetoothGatt silent = connect(first, 1);
        Handler.fireOnlyTimer(20000);
        assert silent.closed == 1 && disconnects == 5;
        Handler.expectIdle();
        BluetoothGatt stalled = connect(first, 1);
        stalled.begin();
        Handler.fireOnlyTimer(8000);
        assert stalled.closed == 1 && disconnects == 6;
        assert connects == 0 && packets == 0;
        Handler.expectIdle();
    }

    private void statistics() {
        Log.take();
        dk.setNotifications(true);
        BluetoothGatt a = connect(first, 1);
        a.setup();
        a.respond(3, 1);
        a.respond(11, 7);
        a.respond(2, 1);
        a.receive((byte) 0xbb, (byte) 10, (byte) 64, (byte) 0);
        a.receive((byte) 0, (byte) 1);
        for (int i = 0; i < 200; i++) {
            SystemClock.advance(25);
            a.live();
        }
        Handler.fireOnlyTimer(5000);
        SystemClock.advance(5000);
        Handler.fireOnlyTimer(5000);
        SystemClock.advance(100);
        a.receive((byte) 4, (byte) 2);
        a.drop(133);
        a.drop(133);
        a.live();
        Handler.expectIdle();
        assert packets == 201 && connects == 1 && disconnects == 1;
        String log = Log.take();
        assert log.contains("mtu=517 status=0");
        assert log.contains("packets=200 arrivalHz=40.0 maxGapMs=25 length=4-4");
        assert log.contains("packets=0 arrivalHz=0.0 maxGapMs=5000 length=n/a");
        assert log.contains("packets=1 arrivalHz=10.0 maxGapMs=5100 length=2-2");
        assert log.contains("totalPackets=201 requested=false processLosses=1 setupFailures=0");
        assert !log.contains(first.getAddress()) && !log.contains("Pico Swift");
        assert new DkStreamStats(1).report(1).contains("arrivalHz=n/a");
    }

    private void queueDelay() {
        checkingFrames = true;
        Log.take();
        dk.setNotifications(true);
        BluetoothGatt a = connect(first, 1);
        a.setup();
        a.respond(3, 1);
        a.respond(11, 7);
        a.respond(2, 1);
        SystemClock.advance(32);
        DkDispatch delivery = (DkDispatch) first.delivery;
        long now = SystemClock.uptimeMillis();
        delivery.dispatchMessage(new android.os.Message(now-12, () -> {
            assert delivery.delayMs()==12;
            a.receive(DkImuTest.first());
            delivery.dispatchMessage(new android.os.Message(now-1, () -> {
                assert delivery.delayMs()==1;
                a.receive(DkImuTest.second());
            }));
            assert delivery.delayMs()==12;
        }));
        assert delivery.delayMs()==-1;
        SystemClock.advance(5000);
        Handler.fireOnlyTimer(5000);
        String report = Log.take();
        assert report.contains("DK capture latency=7 windows=1 min3s=2 max3s=2 atMost100=1");
        assert report.contains("DK fit latency=7 fits=2 invalid=0 stalled=0 ahead=0 maxLagUs=2000 measured=2 delayed=1 maxQueueMs=12");
        dk.disconnectAll();
        assert Log.take().contains("DK fit latency=7 fits=0 invalid=0 stalled=0 ahead=0 maxLagUs=0 measured=0 delayed=0 maxQueueMs=0");
        Handler.expectIdle();
    }

    private BluetoothGatt sw097(int corrupt,int status,boolean refuse) {
        BluetoothGatt g=connect(first,1);
        g.sw097=true;
        g.corrupt=corrupt;
        g.factoryStatus=status;
        g.refuseButton=refuse;
        expectInvalid=corrupt!=0 || status!=0;
        byte[] block=g.factory=new byte[144];
        block[3]=block[51]=0x3f;
        java.util.Arrays.fill(block,96,144,(byte)0xff);
        g.setup();
        g.respond(3,1);
        g.respond(11,99);
        g.respond(2,0);
        assert first.gatt==g && connected.contains(first) && g.closed==0;
        assert g.nextCommand()==(corrupt==1 || refuse?-1:0x12);
        return g;
    }
    private void buttons() {
        byte[] ack=DkImuTest.fromHex("bb120000");
        byte[] one=DkImuTest.fromHex("bb12015e"),two=DkImuTest.fromHex("bb1202bc");
        byte[] three=DkImuTest.fromHex("bb1203e2");
        BluetoothGatt a=sw097(0,0,false);
        a.receive(one);
        a.receive(ack);
        a.receive(ack);
        a.receive(DkImuTest.fromHex("bb12015f"));
        a.receive(DkImuTest.fromHex("bb120461"));
        a.receive(DkImuTest.fromHex("bb12015e00"));
        assert presses==0;
        dk.setNotifications(true);
        assert a.nextCommand()==0x12;
        a.finishButton(0);
        assert a.nextCommand()==11;
        a.receive(one);
        a.receive(one);
        a.respond(11,7);
        a.receive(two);
        a.receive(one);
        a.receive(three);
        assert presses==3 && a.nextCommand()==2;
        a.respond(2,1);
        assert a.nextCommand()==0x12;
        a.receive(three);
        a.finishButton(0);
        a.receive(one);
        assert presses==3;
        a.receive(ack);
        a.receive(three); // stale final notification
        a.receive(one);
        assert presses==4 && a.nextCommand()==-1;
        a.live();
        assert packets==1;
        dk.disconnectAll();
        a.receive(two);
        Handler.expectIdle();

        dk.setNotifications(false);
        BluetoothGatt b=sw097(0,0,false);
        b.respond(0x12,0);
        b.receive(two); // retained counter
        b.receive(three);
        assert presses==6 && b.nextCommand()==0x12;
        b.respond(0x12,0);
        b.receive(one);
        assert presses==7;
        dk.disconnectAll();
        Handler.expectIdle();

        for(int bad:new int[]{1,5,2}) {
            BluetoothGatt temp=sw097(bad==2?0:bad,bad==2?1:0,false);
            if (bad!=1) temp.respond(0x12,0);
            temp.receive(ack);
            temp.receive(one);
            assert presses==(bad==1?7:bad==5?8:9);
            dk.disconnectAll();
            Handler.expectIdle();
        }
        for(int failure=0;failure<3;failure++) {
            BluetoothGatt temp=sw097(0,0,failure==0);
            if (failure==1) temp.finishButton(133);
            if (failure==2) {
                Handler.fireOnlyTimer(2000);
                temp.finishButton(0);
            } else temp.receive(ack);
            temp.receive(one);
            assert presses==9 && temp.closed==0;
            dk.setNotifications(true);
            temp.respond(11,7);
            temp.respond(2,1);
            temp.live();
            dk.disconnectAll();
            dk.setNotifications(false);
            Handler.expectIdle();
        }
        assert packets==4;
        BluetoothGatt stuck=sw097(0,0,false);
        dk.setNotifications(true);
        Handler.fireOnlyTimer(2000);
        assert stuck.closed==1 && stuck.nextCommand()==0x12;
        stuck.finishButton(0);
        assert connected.isEmpty();
        Handler.expectIdle();
        System.out.println("PASS C2210 SW097 checksums, optional factory bank, key ACK, subscription renewal, mode races, failures and reconnect");
    }
    public static void main(String[] args) {
        new DkGattCallbackTest().buttons();
        new DkGattCallbackTest().dualTracker();
        new DkGattCallbackTest().bodyMode();
        new DkGattCallbackTest().failures();
        new DkGattCallbackTest().statistics();
        new DkGattCallbackTest().queueDelay();
        System.out.println("PASS synthetic Android 34 GATT callbacks, role promotion, mode changes, reconnect and failures");
    }
}
