package dev.qph.swift;

import android.app.Application;
import android.bluetooth.*;
import android.content.Intent;
import android.os.Handler;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

/** Exercise production Peripheral, boot receiver, notification and GATT lifecycle. */
public class DkReconnectTest {
    final Application app=new Application();
    final BluetoothAdapter adapter=app.bluetooth.adapter;
    final BluetoothDevice a=new BluetoothDevice("01:02:03:04:05:06");
    final BluetoothDevice b=new BluetoothDevice("02:02:03:04:05:06");
    final DkReconnectService.ResumeReceiver boot=new DkReconnectService.ResumeReceiver();
    final DkReconnectService service=new DkReconnectService();
    final Peripheral p;

    DkReconnectTest() { this(null); }
    DkReconnectTest(DkPipeline pipeline) {
        Platform.home=1;
        Platform.permission=true;
        adapter.bonds.add(a);
        adapter.bonds.add(b);
        app.prefs.put(a.getAddress(),1);
        app.prefs.put("imu_notify",true);
        Platform.owner=p=pipeline==null?new Peripheral(app):new Peripheral(app,pipeline);
    }
    int send(int code,int value) throws Exception {
        Parcel out=new Parcel(0,null);
        assert p.onTransact(code,new Parcel(value,a.getAddress()),out,0);
        return out.value;
    }
    void request(int code,int value) throws Exception {
        assert send(code,value)==1;
    }
    void power(boolean on) {
        adapter.enabled=on;
        app.listener.onReceive(app,new Intent(BluetoothAdapter.ACTION_STATE_CHANGED));
    }
    void ready(BluetoothDevice device,int role,boolean enabled) {
        device.gatt.setup();
        device.gatt.respond(3,role);
        device.gatt.respond(11,enabled?7:99);
        device.gatt.respond(2,enabled?1:0);
    }
    void turnOff() {
        Platform.home=2;
        p.homeChanged();
        service.onDestroy();
        Handler.expectIdle();
    }
    void powerCycle() throws Exception {
        p.resume();
        assert app.starts==1 && !a.automatic && b.gatt==null;
        ready(a,1,true);
        assert app.broadcasts>0;
        p.destroy();
        BluetoothGatt old=a.gatt;
        old.drop(8);
        Handler.fireOnlyTimer(1500);
        assert a.automatic && a.gatt!=old && old.closed==1;
        for (int i=0;i<10;i++) {
            boolean auto=i%2==0;
            assert a.automatic==auto;
            Handler.fireOnlyTimer(auto?(i<4?12000:180000):20000);
            Handler.fireOnlyTimer(new long[]{3000,6000,12000,24000,30000}[Math.min(i,4)]);
        }
        assert a.automatic;
        SystemClock.advance(90000);
        ready(a,1,true);
        assert a.gatt.closed==0;
        old.drop(133);
        assert a.gatt.closed==0;
        a.gatt.drop(8);
        Handler.fireOnlyTimer(1500); // after a successful connection backoff restarts
        assert a.automatic;
        request(19,1);
        assert a.gatt.closed==1 && app.stops==1;
        Handler.expectIdle();
        power(false);
        power(true);
        p.resume();
        Handler.expectIdle(); // manual disconnect survives resume and Bluetooth toggles
        assert send(18,1)==0; // stock automatic timer cannot undo a pause
        assert send(13,1)==BluetoothDevice.BOND_NONE;
        request(14,1);
        assert send(13,1)==BluetoothDevice.BOND_BONDED;
        assert app.starts==2 && !a.automatic;
        ready(a,1,true);
        p.destroy();
        request(22,0);
        assert app.stops==2 && a.gatt.closed==1;
        Handler.expectIdle();
        turnOff();
    }
    void restart() throws Exception {
        adapter.bonds.clear();
        boot.onReceive(app,new Intent("unknown"));
        assert app.starts==0;
        boot.onReceive(app,new Intent(Intent.ACTION_BOOT_COMPLETED));
        assert app.starts==1;
        // Simulate a new process after boot, while Android is still restoring bonds.
        Platform.owner=new Peripheral(app);
        assert service.onStartCommand(null,0,1)==1 && service.active==1;
        assert a.gatt==null;
        Handler.fireOnlyTimer(2000);
        adapter.bonds.add(a);
        adapter.bonds.add(b);
        Handler.fireOnlyTimer(8000);
        assert a.gatt!=null && b.gatt==null;
        ready(a,1,true);
        power(false);
        assert a.gatt.closed==1;
        Handler.expectIdle();
        power(true);
        ready(a,1,true);
        a.gatt.drop(8);
        a.state=BluetoothDevice.BOND_NONE;
        adapter.bonds.remove(a);
        app.listener.onReceive(app,new Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                .putExtra(BluetoothDevice.EXTRA_DEVICE,a)
                .putExtra(BluetoothDevice.EXTRA_BOND_STATE,BluetoothDevice.BOND_NONE));
        assert app.stops==1 && !app.prefs.containsKey(a.getAddress());
        service.onDestroy();
        Handler.expectIdle();
    }
    void two() throws Exception {
        app.prefs.put(b.getAddress(),2);
        p.resume();
        ready(b,1,true);
        ready(a,0,true);
        b.gatt.drop(8);
        a.gatt.respond(3,1);
        a.gatt.respond(11,7);
        a.gatt.respond(2,1);
        BluetoothGatt kept=a.gatt;
        power(false);
        assert kept.closed==1;
        Handler.expectIdle();
        power(true);
        ready(a,1,true);
        ready(b,0,true);
        assert app.starts==1;
        p.destroy();
        turnOff();
    }
    void partialCache() throws Exception {
        adapter.bonds.remove(b);
        app.prefs.put(b.getAddress(),2);
        p.resumeBackground();
        ready(a,1,true);
        BluetoothGatt first=a.gatt;
        Handler.fireTimer(2000);
        assert a.gatt==first && b.gatt==null;
        adapter.bonds.add(b);
        Handler.fireTimer(8000);
        ready(b,0,true);
        assert a.gatt==first && first.closed==0;
        b.state=BluetoothDevice.BOND_NONE;
        b.gatt.drop(8);
        b.state=BluetoothDevice.BOND_BONDED;
        Handler.fireTimer(2000);
        ready(b,0,true);
        b.gatt.drop(8);
        b.state=BluetoothDevice.BOND_NONE;
        Handler.fireTimer(1500);
        b.state=BluetoothDevice.BOND_BONDED;
        Handler.fireTimer(2000);
        ready(b,0,true);
        assert first.closed==0;
        turnOff();
    }
    void chooseOnce() throws Exception {
        // A discovered Android-bonded DK in the map, no Swift selection yet.
        app.prefs.remove(a.getAddress());
        p.resume();
        assert !p.wantsBackground() && app.starts==0 && a.gatt==null;
        assert send(13,1)==BluetoothDevice.BOND_NONE && send(18,1)==0;
        request(14,1); // mock has no createBond method, so re-pairing would fail
        assert send(13,1)==BluetoothDevice.BOND_BONDED;
        assert app.starts==1 && app.prefs.get(a.getAddress()).equals(1) && b.gatt==null;
        ready(a,1,true);
        request(22,0);
        a.gatt.respond(11,99);
        a.gatt.respond(2,0);
        BluetoothGatt idle=a.gatt;
        p.stopped();
        p.stopped();
        assert idle.closed==0 && p.streamSamples()==0 && !p.wantsBackground();
        SystemClock.advance(29999);
        p.resume();
        assert a.gatt==idle && idle.closed==0;
        Handler.expectIdle();
        p.stopped();
        Handler.fireOnlyTimer(30000);
        assert idle.closed==1;
        Handler.expectIdle();
        p.resume();
        assert a.gatt!=idle && !a.automatic;
        ready(a,1,false);
        p.stopped();
        p.destroy();
        assert a.gatt.closed==1;
        Handler.expectIdle();
        turnOff();
    }
    void idleLinks() throws Exception {
        app.prefs.put(b.getAddress(),2);
        request(22,0);
        p.resume();
        ready(a,1,false);
        ready(b,0,false);
        BluetoothGatt first=a.gatt,second=b.gatt;
        p.stopped();
        second.drop(8);
        assert first.closed==0 && second.closed==1;
        p.resume();
        assert first==a.gatt && b.gatt!=second && !b.automatic;
        ready(b,0,false);
        p.stopped();
        request(22,1);
        for (BluetoothGatt g:new BluetoothGatt[]{first,b.gatt}) {
            g.respond(11,7);
            g.respond(2,1);
        }
        assert first==a.gatt && p.wantsBackground();
        p.resume();
        request(22,0);
        for (BluetoothGatt g:new BluetoothGatt[]{first,b.gatt}) {
            g.respond(11,99);
            g.respond(2,0);
        }
        p.stopped();
        request(19,1);
        assert first.closed==1 && b.gatt.closed==0;
        b.gatt.respond(3,1);
        b.gatt.respond(11,99);
        b.gatt.respond(2,0);
        turnOff();
        assert b.gatt.closed==1;
    }
    void pairingAcrossRecreation() throws Exception {
        app.prefs.remove(a.getAddress());
        p.resume();
        a.state=BluetoothDevice.BOND_BONDING;
        request(14,1);
        p.stopped();
        p.destroy();
        assert !p.wantsBackground() && a.gatt==null;
        a.state=BluetoothDevice.BOND_BONDED;
        Handler.fireOnlyTimer(500);
        assert p.wantsBackground() && app.starts==1 && app.prefs.get(a.getAddress()).equals(1);
        BluetoothGatt direct=a.gatt;
        assert service.onStartCommand(null,0,1)==1;
        p.resume();
        p.stopped();
        assert direct!=null && direct==a.gatt && direct.closed==0;
        ready(a,1,true);
        assert p.streamIds().length==1;
        turnOff();
    }
    void delayedBootBonds() {
        // A fresh process cannot see the selected bond during initial adapter startup.
        adapter.bonds.clear();
        Peripheral replacement=Platform.owner=new Peripheral(app);
        assert service.onStartCommand(null,0,1)==1;
        for (long delay:new long[]{2000,8000,30000,30000}) Handler.fireOnlyTimer(delay);
        assert app.stops==0 && a.gatt==null;
        adapter.bonds.add(b);
        adapter.bonds.add(a);
        Handler.fireOnlyTimer(30000);
        assert b.gatt==null;
        ready(a,1,true);
        Platform.home=2;
        replacement.homeChanged();
        service.onDestroy();
        Handler.expectIdle();
    }
    void foregroundRecovery() {
        app.prefs.put(b.getAddress(),2);
        p.resume();
        ready(a,1,true);
        ready(b,0,true);
        BluetoothGatt healthy=a.gatt;
        p.stopped();
        b.gatt.drop(8);
        Handler.fireTimer(1500);
        BluetoothGatt waiting=b.gatt;
        assert b.automatic;
        p.resume();
        BluetoothGatt direct=b.gatt;
        assert waiting.closed==1 && direct!=waiting && !b.automatic;
        waiting.drop(133);
        p.stopped();
        p.resume(); // a direct connection must not be replaced
        assert b.gatt==direct && direct.closed==0;
        ready(b,0,true);
        p.stopped();
        direct.drop(8);
        p.resume(); // replace a pending retry, then let the new handshake finish
        assert b.gatt!=direct && !b.automatic;
        ready(b,0,true);
        p.stopped();
        b.gatt.drop(8);
        Handler.fireTimer(1500);
        BluetoothGatt progress=b.gatt;
        assert b.automatic;
        progress.setup();
        p.resume();
        assert b.gatt==progress && progress.closed==0;
        progress.respond(3,0);
        progress.respond(11,7);
        progress.respond(2,1);
        assert a.gatt==healthy && healthy.closed==0 && p.streamIds().length==2;
        turnOff();
    }
    void lostCallback() throws Exception {
        p.resume();
        ready(a,1,true);
        p.stopped();
        BluetoothGatt silent=a.gatt;
        silent.receive(frame(1,1));
        SystemClock.advance(90000); // a single timer delayed across sleep is not link loss
        Handler.fireOnlyTimer(5000);
        for(int i=0;i<3;i++) {
            assert silent.closed==0;
            SystemClock.advance(5000);
            silent.receive(frame(1,1)); // repeated old notifications cannot mask a stall
            Handler.fireOnlyTimer(5000);
        }
        assert silent.closed==1 && p.streamIds().length==0;
        Handler.fireOnlyTimer(1500);
        assert a.automatic && a.gatt!=silent;
        ready(a,1,true);
        silent.drop(133);
        assert p.streamIds().length==1;
        request(28,0);
        a.gatt.respond(11,99);
        a.gatt.respond(2,1);
        for(int i=0;i<4;i++) {
            SystemClock.advance(5000);
            Handler.fireOnlyTimer(5000);
        }
        assert a.gatt.closed==0; // do not treat a requested idle mode as packet loss
        request(22,0);
        assert a.gatt.closed==1 && app.stops==1;
        turnOff();
    }
    static byte[] frame(int id,int seq) {
        byte[] packet=DkImuTest.first();
        packet[1]=(byte)seq;
        packet[24]=(byte)seq;
        packet[25]=(byte)(id<<3);
        int check=0;
        for (int j=0;j<26;j++) {
            int v=packet[j]&255;
            for(int k=0;k<8;k++) {
                int xor=(v^check)&1;
                check>>>=1;
                if(xor==1) check^=140;
                v>>>=1;
            }
        }
        packet[26]=(byte)check;
        return packet;
    }
    void freshSamples() {
        app.prefs.put(b.getAddress(),2);
        p.resume();
        ready(a,1,true);
        ready(b,0,true);
        int[] reports={0};
        p.stream(()->++reports[0]);
        for(BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,0);
            unit.gatt.respond(2,1);
        }
        assert p.streamState()==2 && p.streamSamples()==0;
        a.gatt.receive(frame(2,1));
        a.gatt.live();
        byte[] bad=frame(1,1);
        bad[5]^=64;
        a.gatt.receive(bad);
        assert p.streamSamples()==0;
        int before=reports[0];
        a.gatt.receive(frame(1,1));
        assert p.streamSamples()==1 && reports[0]==before+1;
        SystemClock.advance(100);
        b.gatt.receive(frame(2,1));
        assert p.streamSamples()==2 && reports[0]==before+2;
        SystemClock.advance(400);
        a.gatt.receive(frame(1,1)); // duplicate cannot refresh expired sample
        Handler.fireTimer(400);
        assert p.streamSamples()==1 && p.streamState()==2;
        SystemClock.advance(100);
        Handler.fireTimer(100);
        assert p.streamSamples()==0 && p.streamState()==2;
        a.gatt.receive(frame(1,2));
        b.gatt.receive(frame(2,2));
        assert p.streamSamples()==2;
        b.gatt.drop(8);
        assert p.streamSamples()==0 && p.streamState()==0;
        a.gatt.respond(11,7);
        a.gatt.respond(2,1);
        p.stream(null);
        p.destroy();
        turnOff();
    }
    void guards() {
        Intent replacement=new Intent(Intent.ACTION_MY_PACKAGE_REPLACED);
        Platform.home=2;
        boot.onReceive(app,replacement);
        Platform.home=1;Platform.permission=false;
        boot.onReceive(app,replacement);
        Platform.permission=true;app.prefs.put("imu_notify",false);
        boot.onReceive(app,replacement);
        app.prefs.put("imu_notify",true);app.prefs.remove(a.getAddress());
        boot.onReceive(app,replacement);
        app.prefs.put(a.getAddress(),1);
        app.deny=true;
        boot.onReceive(app,replacement);
        assert app.starts==0 && a.gatt==null && b.gatt==null;
        app.deny=false;
        boot.onReceive(app,replacement);
        boot.onReceive(app,replacement);
        assert app.starts==1;
        service.deny=true;
        assert service.onStartCommand(null,0,2)==2 && service.finished==1 && a.gatt==null;
        service.onDestroy();
        Handler.expectIdle();
    }
    void performance() throws Exception {
        assert send(25,0)==0 && send(27,0)==-1;
        assert send(26,2)==0 && send(28,3)==0;
        request(26,1); // The stock configuration service has no device-count gate.
        assert send(25,0)==1 && app.prefs.get("performance_policy").equals(true);
        request(26,0);
        app.prefs.put(b.getAddress(),2);
        p.resume();
        ready(a,1,true);
        ready(b,0,true);
        assert send(25,0)==0 && send(27,0)==1;
        int writes=a.gatt.writes+b.gatt.writes;
        request(26,1);
        assert send(25,0)==1 && send(27,0)==1;
        assert a.gatt.writes+b.gatt.writes==writes; // No tracker mode or IMU subscription change.
        assert a.gatt.priority==1 && b.gatt.priority==1;
        Intent event=app.sentBroadcasts.get(app.sentBroadcasts.size()-1);
        assert event.getAction().equals("com.pvr.btperipheral.adapter.action.PERFORMANCE_MODE_STATE_CHANGED");
        assert event.getIntExtra("com.pvr.btperipheral.adapter.extra.STATE",-1)==1;
        b.gatt.updated(40,0,0);
        b.gatt.updated(10,0,133);
        assert send(25,0)==1; // This getter reports configured policy, never negotiated timing.
        request(22,0);
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,99);
            unit.gatt.respond(2,0);
        }
        assert send(23,0)==0 && send(25,0)==1 && send(27,0)==0;
        request(26,0);
        assert send(25,0)==0 && a.gatt.priority==0 && b.gatt.priority==0;
        writes=a.gatt.writes+b.gatt.writes;
        request(26,1);
        assert send(25,0)==1 && send(23,0)==0;
        assert a.gatt.writes+b.gatt.writes==writes && a.gatt.priority==1 && b.gatt.priority==1;
        request(26,0);
        request(22,1);
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,7);
            unit.gatt.respond(2,1);
        }
        // The independent frequency ABI changes real tracker commands and reads their replies.
        request(28,0);
        assert send(27,0)==-1;
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,99);
            unit.gatt.respond(2,1);
        }
        assert send(27,0)==0;
        request(28,1);
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,7);
            unit.gatt.respond(2,1);
        }
        assert send(27,0)==1;
        request(28,2);
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,0);
            unit.gatt.respond(2,1);
        }
        assert send(27,0)==2 && send(25,0)==0;
        request(26,1);
        BluetoothGatt old=b.gatt;
        old.drop(8);
        assert send(25,0)==1; // Losing a link cannot erase the user's configuration policy.
        old.updated(10,0,0);
        assert send(25,0)==1;
        Peripheral restored=new Peripheral(app);
        Parcel readback=new Parcel(0,null);
        assert restored.onTransact(25,new Parcel(0,null),readback,0) && readback.value==1;
        turnOff();
    }
    // One link exposes interval control, the other only supports Android's
    // public priority hint. Observe both requests in the same calibration.
    public static final class IntervalGatt extends BluetoothGatt {
        int interval, changes;
        IntervalGatt(BluetoothGattCallback callback) { super(callback); }
        public boolean requestLeConnectionUpdate(int min,int max,int latency,int timeout,int low,int high) {
            assert min==max && latency==0;
            interval=min;
            ++changes;
            return true;
        }
    }
    void checkCalibrationPolicy(IntervalGatt exact,int global,int performance,int step) throws Exception {
        boolean capturing=step==2;
        boolean high=capturing || global==1 || performance==1;
        assert exact.changes==step && exact.interval==(high?10:24) && exact.priorityRequests==0;
        assert a.gatt.priorityRequests==step && a.gatt.priority==(high?1:0);
        assert send(27,0)==(capturing?2:global);
        assert send(23,0)==global && app.prefs.get("imu_notify").equals(global==1);
        assert send(25,0)==performance && app.prefs.get("performance_policy").equals(performance==1);
    }
    void calibrationPolicy(int global,int performance) throws Exception {
        BluetoothDevice precise=new BluetoothDevice("03:02:03:04:05:06") {
            @Override public BluetoothGatt connectGatt(android.content.Context context,boolean automatic,
                    BluetoothGattCallback callback,int transport,int phy,Handler handler) {
                return gatt=new IntervalGatt(callback);
            }
        };
        adapter.bonds.add(precise);
        app.prefs.put(precise.getAddress(),2);
        request(22,global);
        request(26,performance);
        p.resume();
        ready(a,1,global==1);
        ready(precise,0,global==1);
        IntervalGatt exact=(IntervalGatt)precise.gatt;
        checkCalibrationPolicy(exact,global,performance,1);
        request(24,1);
        for (BluetoothGatt link:new BluetoothGatt[]{a.gatt,exact}) {
            assert send(27,0)==-1; // do not report success after only one acknowledgement
            link.respond(11,0);
            link.respond(2,1);
        }
        checkCalibrationPolicy(exact,global,performance,2);
        request(24,0);
        for (BluetoothGatt link:new BluetoothGatt[]{a.gatt,exact}) {
            assert send(27,0)==-1;
            link.respond(11,global==1?7:99);
            link.respond(2,global);
        }
        checkCalibrationPolicy(exact,global,performance,3);
        turnOff();
    }
    void performanceDuringSetup() throws Exception {
        request(22,0);
        request(26,1);
        p.resume();
        a.gatt.setup();
        a.gatt.respond(3,1);
        assert a.gatt.priority==1 && a.gatt.priorityRequests==1;
        // Command 11 already requested HIGH. The new policy must be applied
        // after both command replies, without changing the tracker mode.
        request(26,0);
        assert send(25,0)==0 && a.gatt.priorityRequests==1;
        a.gatt.respond(11,99);
        a.gatt.respond(2,0);
        assert send(27,0)==0 && a.gatt.priority==0 && a.gatt.priorityRequests==2;
        request(22,0);
        assert a.gatt.priorityRequests==2; // Reconciliation alone must not re-request it.

        // Reconnecting applies the saved policy during its new command 11.
        BluetoothGatt first=a.gatt;
        first.drop(8);
        Handler.fireOnlyTimer(1500);
        a.gatt.setup();
        a.gatt.respond(3,1);
        assert a.gatt!=first && a.gatt.priority==0 && a.gatt.priorityRequests==1;
        a.gatt.respond(11,99);
        // A policy change while command 2 is pending needs the same replay.
        request(26,1);
        assert a.gatt.priorityRequests==1;
        a.gatt.respond(2,0);
        assert send(25,0)==1 && send(27,0)==0 && a.gatt.priority==1 && a.gatt.priorityRequests==2;
        request(22,0);
        assert a.gatt.priorityRequests==2;

        BluetoothGatt second=a.gatt;
        second.drop(8);
        Handler.fireOnlyTimer(1500);
        ready(a,1,false);
        assert a.gatt!=second && a.gatt.priority==1 && a.gatt.priorityRequests==1;
        assert send(25,0)==1 && send(23,0)==0 && send(27,0)==0;
        turnOff();
    }
    public static void main(String[] args) throws Exception {
        new DkReconnectTest().powerCycle();
        new DkReconnectTest().restart();
        new DkReconnectTest().two();
        new DkReconnectTest().partialCache();
        new DkReconnectTest().chooseOnce();
        new DkReconnectTest().idleLinks();
        new DkReconnectTest().pairingAcrossRecreation();
        new DkReconnectTest().delayedBootBonds();
        new DkReconnectTest().foregroundRecovery();
        new DkReconnectTest().lostCallback();
        new DkReconnectTest().freshSamples();
        new DkReconnectTest().guards();
        new DkReconnectTest().performance();
        new DkReconnectTest().performanceDuringSetup();
        for (int global:new int[]{0,1}) for (int performance:new int[]{0,1})
            new DkReconnectTest().calibrationPolicy(global,performance);
        System.out.println("PASS two DK calibration modes, LE intervals and public priority across all four global/performance settings");
        String logs=Log.take();
        assert !logs.contains("01:02:03") && logs.contains("waiting for bonded DK");
        System.out.println("PASS DK power cycle, delayed bonds, pairing across recreation, foreground retry, silent link, manual stop, both roles, permissions, service denial");
    }
}
