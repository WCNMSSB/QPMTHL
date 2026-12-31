package dev.qph.connect;

import android.app.Activity;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Messenger;
import android.os.Handler;
import android.util.Log;
import dev.qph.swift.DkVrService;
import dev.qph.swift.Platform;

/** Use both production endpoints with a queued Messenger and test package manager. */
public class DkSessionTest {
    public static void main(String[] args) {
        Activity a = new Activity();
        a.finishing = true;
        DkSession.install(a);
        assert a.callback == null;
        a.finishing = false;
        DkSession.install(a);
        a.pm.same = false;
        a.callback.onActivityStarted(a);
        a.pm.same = true;
        a.pm.installed = false;
        a.callback.onActivityStarted(a);
        assert a.binds == 0;
        a.pm.installed = true;
        a.accepted = false;
        a.callback.onActivityStarted(a);
        assert a.binds == 1 && a.releases == 1;
        a.accepted = true;
        a.callback.onActivityStarted(a);
        a.callback.onActivityStarted(a);
        assert a.binds == 2;
        DkVrService service = new DkVrService();
        IBinder old = service.onBind(null);
        ServiceConnection first = a.connection;
        Messenger.sender = 99;
        first.onServiceConnected(a.component, old);
        Messenger.deliver(42);
        assert Platform.dk.starts == 0;
        service.pm.same = false;
        Messenger.sender = 73;
        first.onServiceConnected(a.component, old);
        Messenger.deliver(42);
        assert Platform.dk.starts == 0;
        service.pm.same = true;
        // An older count-only client cannot activate a newer protocol session.
        android.os.Message legacy = android.os.Message.obtain(null,1);
        legacy.replyTo = new Messenger(new Handler(android.os.Looper.getMainLooper()));
        Messenger.sender = 73;
        new Messenger(old).send(legacy);
        Messenger.deliver(42);
        assert Platform.dk.starts == 0 && Messenger.tasks.isEmpty();
        Messenger.sender = 73;
        first.onServiceConnected(a.component, old);
        a.callback.onActivityStopped(a);
        assert !service.onUnbind(null);
        a.callback.onActivityStarted(a);
        IBinder current = service.onBind(null);
        Messenger.deliver(42); // stale request from the old binding
        assert Platform.dk.starts == 0;
        first.onServiceConnected(a.component, old);
        assert Messenger.tasks.isEmpty();
        Messenger.sender = 73;
        a.connection.onServiceConnected(a.component,current);
        Messenger.deliver(42);
        assert Platform.dk.starts == 1;
        Messenger.deliver(73);
        assert Log.take().contains("DK VR transport=-3");
        // Per-frame historical head requests use the same authenticated binding.
        java.util.ArrayList<byte[]> heads=new java.util.ArrayList<>();
        BodyState.pose=new byte[72]; BodyState.pose[10]=17;
        Messenger.sender=42;
        Platform.dk.requestHead(123456789L,heads::add);
        assert heads.isEmpty();
        Messenger.deliver(73);
        assert BodyState.stamp==123456789L && heads.isEmpty();
        Messenger.deliver(42);
        assert heads.size()==1 && java.util.Arrays.equals(heads.get(0),BodyState.pose);
        assert Handler.timers.size()==1;
        // A timeout completes once; a later response cannot resurrect the frame.
        Platform.dk.requestHead(123456790L,heads::add);
        Handler.expireHead();
        assert heads.size()==2 && heads.get(1)==null;
        Messenger.deliver(73);
        Messenger.deliver(42);
        assert heads.size()==2 && Handler.timers.size()==1;
        BodyState.pose=new byte[71];
        Platform.dk.requestHead(123456791L,heads::add);
        Messenger.deliver(73);
        Messenger.deliver(42);
        assert heads.size()==3 && heads.get(2)==null;
        Messenger.sender = 42;
        Platform.dk.status = 2;
        Platform.dk.observer.run();
        Platform.dk.observer.run();
        Messenger.deliver(73);
        assert Messenger.tasks.isEmpty() && Log.take().contains("DK VR transport=2 fresh=0");
        assert BodyState.latest.length == 0;
        Messenger.sender = 42;
        // Same transport/sample count, but one true connection: it must publish.
        Platform.dk.ids = new int[]{7};
        Platform.dk.observer.run();
        Messenger.deliver(73);
        assert java.util.Arrays.equals(BodyState.latest,new int[]{7});
        assert Log.take().contains("DK VR transport=2 fresh=0");
        int publications = BodyState.publications;
        Messenger.sender = 42;
        Handler.heartbeat();
        Messenger.deliver(73);
        assert BodyState.publications == publications + 1;
        Log.take();
        // Authentication alone does not make malformed or stale IDs usable.
        for (int[] ids : new int[][]{{7,7},{0},{32},{7,1}}) {
            Messenger.sender = 42;
            Platform.dk.ids = ids;
            Platform.dk.observer.run();
            Messenger.deliver(73);
            assert BodyState.publications == publications + 1;
        }
        Platform.dk.ids = new int[]{7,13};
        for (int n : new int[]{1,2,1,0}) {
            Messenger.sender = 42;
            Platform.dk.samples = n;
            Platform.dk.observer.run();
            Platform.dk.observer.run();
            Messenger.deliver(73);
            assert Messenger.tasks.isEmpty() && Log.take().contains("DK VR transport=2 fresh=" + n);
        }
        Messenger.sender = 42;
        Platform.dk.wear=true;
        Platform.dk.samples=2;
        Platform.dk.observer.run();
        Messenger.deliver(73);
        BodyState.motion=new byte[536];
        BodyState.motion[42]=1;
        Messenger.sender=42;
        Platform.dk.locate(123456792L,heads::add);
        Messenger.deliver(73);
        Messenger.deliver(42);
        assert BodyState.stamp==123456792L && heads.get(3)[42]==1;
        byte[] frame=new byte[5768];
        frame[123]=41;
        Platform.dk.solved(frame);
        Messenger.deliver(73);
        assert java.util.Arrays.equals(BodyState.frame,frame);
        Messenger.sender=42;
        Platform.dk.wear=false;
        Platform.dk.observer.run();
        Messenger.deliver(73);
        assert BodyState.frame==null;
        Log.take();
        Messenger.sender=42;
        Platform.dk.status = 1;
        Platform.dk.observer.run();
        a.callback.onActivityDestroyed(a);
        service.onUnbind(null);
        Messenger.deliver(73); // late result cannot reactivate the game
        assert !Log.take().contains("DK VR transport=");
        assert a.callback == null && a.binds == a.releases;
        assert BodyState.latest == null && Handler.timers.isEmpty();
        service.onDestroy();
        assert Platform.dk.releases == 1 && Platform.dk.observer == null;
        assert Messenger.tasks.isEmpty();
        System.out.println("PASS DK VR lifecycle, status, authenticated historical head lookup, timeout and stale messages");
    }
}
