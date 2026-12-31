package dev.qph.swift;

import android.app.*;
import android.bluetooth.*;
import android.content.Intent;
import android.os.*;
import java.lang.Process;
import android.view.View;
import com.pvr.swift.MainV1Activity;
import com.pvr.swift.fragment.ConnectFragment;
import com.pvr.swift.util.CalibrateManager;
import dev.qph.connect.BodyFixture;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipFile;
import static java.lang.Math.*;

/** Real-time two-peripheral exercise. All hardware/OS inputs are local fixtures. */
public final class OperationTest {
    final Application app=new Application();
    final MainV1Activity tracker=new MainV1Activity();
    final Activity game=new Activity(),connect=new Activity();
    final DkVrService service=new DkVrService();
    final Platform lifecycle=new Platform();
    final BluetoothDevice a=new BluetoothDevice("01:02:03:04:05:06");
    final BluetoothDevice b=new BluetoothDevice("02:02:03:04:05:06");
    final CalibrateManager manager;
    final CalibrationClicks cards;
    final ConnectFragment fragment=new ConnectFragment(tracker);
    final TrackerClicks ui;
    final ConnectClicks pc;
    final String route;
    final Peripheral p;
    final DkPipeline pipe;
    final int hz;
    final boolean window,reverse,fallback;
    final int expectedStarts;
    volatile TimedWorker worker;
    volatile String roles;
    int starts,seq;
    long origin,next;
    OperationTest(String[] args) throws Exception {
        WindowFixture.setup(args);
        File dk=new File(args[3]);
        app.storage=new File(args[5]);
        hz=Integer.parseInt(args[6]);
        route=args[7];
        window=route.equals("window") || route.equals("sw097");
        fallback=route.equals("fallback");
        WindowFixture.supported=!fallback;
        expectedStarts=fallback?2:1;
        reverse=!window;
        if (reverse) assert new SwiftSettings(app.storage).saveHeight(180);
        app.bluetooth.adapter.bonds.add(a);
        app.bluetooth.adapter.bonds.add(b);
        app.prefs.put(a.getAddress(),1);
        app.prefs.put(b.getAddress(),2);
        app.prefs.put("imu_notify",true);
        app.prefs.put("performance_policy",reverse);
        set("app",app);
        pipe=new DkPipeline(new DkPipeline.Launcher() {
            @Override public int heightCm() { return new DkRuntime(app).heightCm(); }
            @Override public Process start() throws IOException {
                ++starts;
                try (ZipFile apk=new ZipFile(new File(dk.getParentFile(),"QPHTracker.apk"));
                     InputStream list=apk.getInputStream(apk.getEntry("assets/qph/dk-runtime.sha256"))) {
                    DkRuntime.verify(dk,list);
                }
                ProcessBuilder pb=new ProcessBuilder(args[0],new File(dk,"qph-dk-input").getAbsolutePath());
                pb.directory(dk);
                pb.environment().clear();
                pb.environment().put("LD_LIBRARY_PATH",args[4]);
                pb.redirectError(new File("/dev/null"));
                return worker=new TimedWorker(pb.start());
            }
        },SystemClock::elapsedRealtimeNanos,text->{
            if (text.startsWith("DK calibrated, slot roles=")) roles=text.substring(text.indexOf('=')+1);
            System.out.println("[worker] "+text);
        });
        p=new Peripheral(app,pipe);
        set("peripheral",p);
        Platform.chooseDeveloper();
        assert Platform.homeVersion()==1 && new DkRuntime(app).heightCm()==(reverse?180:0);
        assert Platform.service("peripheral_service")==p;
        File trackerApk=new File(dk.getParentFile(),"QPHTracker.apk");
        CalibrationLayout layout=new CalibrationLayout(trackerApk);
        manager=new CalibrateManager(tracker,layout.card(0x7f090091));
        ui=new TrackerClicks(trackerApk,this);
        cards=new CalibrationClicks(this,layout);
        pc=new ConnectClicks(new File(dk,"../../QPHConnect/QPHConnect.apk"),this);
    }
    static void set(String name,Object value) throws Exception {
        Field f=Platform.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null,value);
    }
    int send(int code,int value) {
        Parcel out=new Parcel(0,null);
        try { assert p.onTransact(code,new Parcel(value,a.getAddress()),out,0); }
        catch (RemoteException failure) { throw new AssertionError(failure); }
        return out.value;
    }
    static void click(View view) {
        assert view.enabled && view.click!=null;
        view.click.onClick(view);
        Handler.drain();
    }
    static void waitUntil(long ns) throws Exception {
        do {
            Handler.drain();
            long left=ns-System.nanoTime();
            if (left<=0) return;
            TimeUnit.NANOSECONDS.sleep(min(left,2000000L));
        } while (true);
    }
    static void await(BooleanSupplier condition,long ms,String message) throws Exception {
        long end=System.nanoTime()+ms*1000000;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime()>=end) throw new AssertionError(message);
            waitUntil(System.nanoTime()+1000000L);
        }
    }
    void ready(BluetoothDevice unit,int primary) {
        BluetoothGatt g=unit.gatt;
        assert g!=null;
        g.factory=Leg.factory();
        // Synthetic matrices, the same erased bank and response framing as C2210 SW097.
        g.sw097=window || fallback || (route.equals("connect") && unit==b);
        if (g.sw097) Arrays.fill(g.factory,96,144,(byte)0xff);
        g.setup();
        g.respond(3,primary);
        g.respond(11,7);
        g.respond(2,1);
        if (g.nextCommand()==0x12) g.respond(0x12,0);
        Handler.drain();
    }
    void fast() {
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            BluetoothGatt g=unit.gatt;
            g.respond(11,0);
            g.respond(2,1);
            if (g.nextCommand()==0x12) g.respond(0x12,0);
            g.updated(10,0,0);
        }
        Handler.drain();
        assert p.streamState()==2;
    }
    void play() {
        pc.launchGame();
        resumeGame();
    }
    void resumeGame() {
        game.callback.onActivityStarted(game);
        assert game.binds>0;
        game.connection.onServiceConnected(game.component,service.onBind(new Intent()));
        Handler.drain();
    }
    void stop() {
        game.callback.onActivityStopped(game);
        service.onUnbind(new Intent());
        Handler.drain();
        assert BodyFixture.poll()==null;
    }
    void open() throws Exception {
        final String request="dev.qph.connect.DK_CALIBRATION";
        if (route.equals("direct")) {
            play();
            pc.installed=false;
            assert pc.calibrate(false,false)==null;
            pc.installed=true;
            assert pc.calibrate(true,false)==null;
            assert tracker.getIntent()==null && !manager.dialog.isShowing();
            ui.loaded=false;
            ui.home(pc.calibrate(false,true));
            Intent pending=tracker.getIntent();
            assert pending.getBooleanExtra(request,false) && ui.opens==0;
            ready(a,1);
            ui.resume();
            assert ui.opens==0;
            ready(b,0);
            fast();
            assert Platform.dkCalibrationTarget(false) && fragment.missing.getAsBoolean();
            fragment.visible=false;
            ui.loaded=true;
            waitUntil(System.nanoTime()+250000000L);
            assert ui.opens==0 && pending.getBooleanExtra(request,false);
            ui.resume();
            ui.resume();
            assert !pending.getBooleanExtra(request,false);
            assert p.streamState()==2;
        } else {
            ui.prefix=true;
            assert ui.launch(ui.icon())==null;
            ui.prefix=false;
            ui.home(ui.icon());
            assert !manager.dialog.isShowing() && !Platform.dkCalibrationTarget(false);
            assert fragment.missing.getAsBoolean();
            ui.loaded=false;
            assert fragment.missing.getAsBoolean();
            ui.loaded=true;
            ready(a,1);
            ready(b,0);
            assert Platform.dkCalibrationTarget(false);
            ui.bindButton();
            if (window || fallback) {
                click(fragment.button);
                fast();
            } else {
                lifecycle.onActivityStopped(tracker);
                play();
                fast();
                assert Arrays.equals(BodyFixture.ids,new byte[]{1,2});
                ui.home(pc.calibrate(true,true));
                assert !tracker.getIntent().getBooleanExtra(request,false);
                ui.resume();
                // A second request with the dialog open cannot double-open it.
                ui.home(pc.calibrate(false,true));
                assert !tracker.getIntent().getBooleanExtra(request,false);
            }
        }
        System.out.println("DEX Tracker: "+route+" -> MainActivity -> V1 -> ConnectFragment -> CalibrateManager");
        assert ui.opens==1 && manager.dialog.shows==1 && manager.dialog.isShowing();
        assert send(25,0)==(reverse?1:0) && send(23,0)==1;
        assert BodyFixture.poll()==null;
        if (window) {
            assert cards.first;
            cards.press(0);
            assert !cards.first;
        }
        if (fallback) unsupportedWindow();
        cards.press(1);
        assert !cards.buttons[1].enabled && cards.guides[1].getText().toString().contains("正在检查");
        next=System.nanoTime();
        if (!fallback) origin=next;
        int first=seq;
        while (cards.stage==0 && seq-first<hz*31) {
            pair(Leg.STAND,Leg.STAND,1.7);
            if (cards.buttons[1].enabled && cards.stage==0) throw new AssertionError(cards.guides[1].getText());
        }
        assert cards.stage==1 && cards.starts==1 && pipe.ready();
        System.out.println("DK "+(window?"window":"Connect")+" start at "+hz+"Hz, warmup pairs="+seq);
    }
    void unsupportedWindow() throws Exception {
        cards.press(1);
        assert !cards.buttons[1].enabled;
        origin=next=System.nanoTime();
        while (seq<hz*31 && !cards.buttons[1].enabled) pair(Leg.STAND,Leg.STAND,1.7);
        assert WindowFixture.closed==1 && WindowFixture.locations==0;
        assert cards.guides[1].getText().toString().contains("互联 VR") && cards.buttons[1].enabled;
        assert cards.stage==0 && !pipe.calibrated() && BodyFixture.poll()==null;
        assert manager.dialog.isShowing() && starts==1;
        for (BluetoothDevice unit:new BluetoothDevice[]{a,b}) {
            unit.gatt.respond(11,7);
            unit.gatt.respond(2,1);
        }
        Handler.drain();
        assert worker.waitFor(5,TimeUnit.SECONDS);
        lifecycle.onActivityStopped(tracker);
        play();
        fast();
        ui.home(pc.calibrate(false,true));
        ui.resume();
        assert ui.opens==1 && manager.dialog.shows==1 && cards.buttons[1].enabled;
        assert !tracker.getIntent().getBooleanExtra("dev.qph.connect.DK_CALIBRATION",false);
        System.out.println("PASS DK missing headless capability -> original window retry via Connect VR");
    }
    void pair(Leg left,Leg right,double y) throws Exception { pair(left,right,y,1.35,1.35,7); }
    void pair(Leg left,Leg right,double y,double lh,double rh,int flags) throws Exception {
        waitUntil(next);
        WindowFixture.scene(y);
        BodyFixture.scene(y,lh,rh,flags);
        radio(left,right);
    }
    void radio(Leg left,Leg right) {
        long elapsed=System.nanoTime()-origin;
        a.gatt.receive((reverse?right:left).radio(1,seq,elapsed));
        byte[] second=(reverse?left:right).radio(2,seq,elapsed);
        if (fallback) {
            // Two controller links have independent notification schedules.
            new Handler().postDelayed(()->b.gatt.receive(second),11+seq%5);
        } else b.gatt.receive(second);
        ++seq;
        next+=1000000000L/hz;
        if (next<=System.nanoTime()) next=System.nanoTime()+1000000000L/hz;
        Handler.drain();
    }
    void phase(int index,Leg fixed,double height) throws Exception {
        final int need=index==1?101:81;
        cards.samples=-1;
        for (int i=0;cards.samples<0 && i<4*hz;i++) pair(fixed,fixed,height);
        int count=cards.samples;
        assert count>0;
        if (hz<=11) {
            assert cards.done==index-1 && cards.guides[index].getText().toString().contains("/"+need);
        }
        int extra=0;
        while (cards.done<index && extra<11*hz) {
            pair(fixed,fixed,height);
            ++extra;
        }
        assert cards.done==index && cards.mask==0 : "stage "+index+" mask "+cards.mask;
        System.out.println("DK stage "+index+" three-second records="+count+", extra pairs="+extra+", mask="+cards.mask);
    }
    void bend(int sign) throws Exception {
        for (int i=0;i<hz;i++) {
            double u=PI*(i+1)/hz;
            Leg k=Leg.bend(u,sign);
            pair(k,k,1.7-.125*(1-sign*cos(u)));
        }
    }
    void calibrate() throws Exception {
        phase(1,Leg.STAND,1.7);
        assert !pipe.calibrated() && BodyFixture.poll()==null;
        bend(1);
        cards.press(2);
        phase(2,Leg.SQUAT,1.45);
        assert !pipe.calibrated() && BodyFixture.poll()==null;
        bend(-1);
        cards.press(3);
        for (int i=0;i<4*hz;i++) {
            double time=(i+.5)/hz;
            pair(Leg.step(time,0),Leg.step(time,1),1.7);
        }
        for (int i=0;cards.avatars==0 && i<2*hz && (cards.done<3 || cards.mask==0);++i)
            pair(Leg.STAND,Leg.STAND,1.7);
        assert cards.done==3 && cards.avatars==1 && cards.delays==3 : "dynamic mask "+cards.mask;
        assert cards.mask==0 : "dynamic mask "+cards.mask;
        assert cards.starts==3 && cards.finishes==1 && cards.dismissed==1 && !manager.dialog.isShowing();
        assert pipe.calibrated() && !DkCalibrationUi.showing();
        assert (reverse?"8/7":"7/8").equals(roles) : "slot roles "+roles;
        if (window) {
            await(()->WindowFixture.closed==WindowFixture.attempts,2000,"window JNI still active");
            assert WindowFixture.attempts==1 && WindowFixture.locations>=2*(101+81);
            System.out.println("PASS DK signed ordinary-window JNI -> "+WindowFixture.locations+" tracked samples and release");
        } else assert WindowFixture.attempts==(fallback?1:0);
        lifecycle.onActivityStopped(tracker);
        lifecycle.onActivityDestroyed(tracker);
        assert pipe.calibrated() && starts==expectedStarts;
        if (window) {
            for (int i=0;i<hz;i++) pair(Leg.STAND,Leg.STAND,1.7);
            assert pipe.calibrated() && !p.bodyReady();
            play();
        }
        assert send(25,0)==(reverse?1:0) && p.bodyReady();
        assert Arrays.equals(BodyFixture.ids,new byte[]{1,2});
        assert starts==expectedStarts && BodyFixture.poll()==null;
        System.out.println("DK dynamic mask=0, DEX AvatarActivity requested, dialog closed, vendor session retained");
    }
    long freshAfter(long stamp) throws Exception {
        for (int i=0;i<hz;i++) {
            pair(Leg.STAND,Leg.STAND,1.7);
            waitUntil(next-2000000L);
            ByteBuffer joints=BodyFixture.read();
            if (joints!=null && joints.getLong(8)>stamp) return joints.getLong(8);
        }
        throw new AssertionError("no fresh body after tracking resumed");
    }
    void recovery() throws Exception {
        long stamp=freshAfter(0);
        for (int missing:new int[]{2,4,1}) {
            // The XR runtime can have a valid cached pose with TRACKED bits
            // clear. The game must lose the body before the radio link expires.
            long clears=worker.clears;
            byte[] old=BodyFixture.latest;
            assert old!=null && BodyFixture.poll()!=null;
            BodyFixture.scene(1.7,1.35,1.35,7^missing);
            assert BodyFixture.motion(SystemClock.elapsedRealtimeNanos()-2000000L)==null;
            assert BodyFixture.poll()==null : "JNI did not immediately clear body";
            BodyFixture.frame(old);
            assert BodyFixture.poll()==null : "late reply after tracking loss";
            int replies=Messenger.delivered[7], requests=Messenger.delivered[5];
            for (int i=0;i<hz;i++) {
                pair(Leg.STAND,Leg.STAND,1.7,1.35,1.35,7^missing);
                waitUntil(next-2000000L);
                assert BodyFixture.poll()==null;
                if (i>=2 && Messenger.delivered[7]>replies && BodyFixture.latest==null) break;
            }
            assert Messenger.delivered[5]>requests && Messenger.delivered[7]>replies && BodyFixture.latest==null :
                "lost "+missing+", body messages="+(Messenger.delivered[7]-replies)+", last cleared="+(BodyFixture.latest==null);
            assert pipe.calibrated() && p.bodyReady();
            assert worker.clears>clears : "worker did not discard old support after XR loss";
            stamp=freshAfter(stamp);
        }
        byte[] previous=BodyFixture.latest;
        BodyFixture.recenter();
        BodyFixture.frame(previous);
        assert BodyFixture.poll()==null;
        stamp=freshAfter(stamp);
        // A short loss of sensor data expires the XR frame at 250 ms.
        // The GATT owner can retain the same live pair for up to 500 ms.
        waitUntil(System.nanoTime()+275000000L);
        assert BodyFixture.poll()==null && pipe.calibrated();
        next=System.nanoTime();
        stamp=freshAfter(stamp);
        previous=BodyFixture.latest;
        long oldOwner=worker.clears;
        stop();
        assert game.releases==1 && game.connection==null;
        for (int i=0;i<hz/2;i++) pair(Leg.STAND,Leg.STAND,1.7);
        assert pipe.calibrated() && !p.bodyReady() && BodyFixture.poll()==null;
        resumeGame();
        assert game.binds==2 && p.bodyReady() && BodyFixture.poll()==null;
        BodyFixture.frame(previous);
        assert BodyFixture.poll()==null;
        freshAfter(stamp);
        assert worker.clears>oldOwner : "new client inherited the old pose baseline";
        assert starts==expectedStarts;
        System.out.println("PASS DK immediate hands/head loss, stale replies, XR reset, 250 ms expiry and VR rebind");
        if (window) {
            a.gatt.drop(8);
            Handler.drain();
            assert !pipe.calibrated() && !p.bodyReady() && BodyFixture.poll()==null;
            assert Arrays.equals(BodyFixture.ids,new byte[]{2});
            System.out.println("PASS DK live GATT disconnect clears pose");
        } else if (route.equals("direct")) {
            // Keep just one leg live. Neither old samples nor the other
            // leg's continuing radio traffic may preserve calibration.
            long end=System.nanoTime()+650000000L;
            while (next<end) {
                waitUntil(next);
                a.gatt.receive(Leg.STAND.radio(1,seq++,System.nanoTime()-origin));
                next+=1000000000L/hz;
                Handler.drain();
            }
            assert p.streamSamples()==1 && !pipe.calibrated() && !p.bodyReady() && BodyFixture.poll()==null;
            System.out.println("PASS DK single-leg silence clears calibration");
        } else {
            assert send(22,0)==1;
            Handler.drain();
            assert send(23,0)==0 && !pipe.calibrated() && !p.bodyReady() && BodyFixture.poll()==null;
            System.out.println("PASS DK opt-out clears calibration in VR");
        }
    }
    void run() throws Exception {
        open();
        calibrate();
        new BodyPlayback().run(this);
        recovery();
        stop();
        assert send(22,0)==1;
        Handler.drain();
        assert !pipe.calibrated();
        assert worker.waitFor(5,TimeUnit.SECONDS);
        System.out.println("PASS DK "+hz+"Hz "+route+" radio to server listener");
    }
    public static void main(String[] args) throws Exception {
        BodyFixture.open(args[0],args[1],args[2]);
        OperationTest test=null;
        try {
            test=new OperationTest(args);
            try { test.run(); } finally {
                if (WindowFixture.failure!=null) throw new AssertionError(WindowFixture.failure);
                if (test.ui.d.problem!=null) throw test.ui.d.problem;
                if (test.pc.d.problem!=null) throw test.pc.d.problem;
            }
        } finally {
            if (test!=null) { test.pipe.stop(); if (test.worker!=null) test.worker.report(); }
            BodyFixture.close();
        }
    }
}
