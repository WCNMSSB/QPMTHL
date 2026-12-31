package dev.qph.connect;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import java.util.Arrays;

/** Only StreamingGameActivity owns the binding. No Bluetooth work on the rendering thread. */
final class DkSession implements Application.ActivityLifecycleCallbacks {
    private static final String TAG = "Q3Connect";
    private static final String SWIFT = "com.pvr.swift";
    private static final ComponentName SERVICE = new ComponentName(SWIFT, "dev.qph.swift.DkVrService");
    private static final int REQUEST = 1, STATUS = 2, HEAD_REQUEST = 3, HEAD_REPLY = 4,
            MOTION_REQUEST=5, MOTION_REPLY=6, BODY=7, PROTOCOL=4;
    private Link link;

    static void install(Activity game) {
        if (!game.isFinishing() && !game.isDestroyed())
            game.registerActivityLifecycleCallbacks(new DkSession());
    }

    private final class Link implements ServiceConnection {
        final Activity game;
        final int uid;
        Handler receiver;
        Messenger remote;
        int state = Integer.MIN_VALUE, samples;
        int[] connected;
        boolean ready;
        Link(Activity game, int uid) { this.game = game; this.uid = uid; }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (link != this || !SERVICE.equals(name)) return;
            if (remote!=null) BodyState.publish(null);
            ready=false;
            remote=new Messenger(binder);
            receiver = new Handler(Looper.getMainLooper()) {
                @Override public void handleMessage(Message reply) {
                    if (link != Link.this || receiver != this || reply.sendingUid != uid) return;
                    try {
                        Bundle data = reply.peekData();
                        if (data == null || data.getInt("protocol",0) != PROTOCOL) return;
                        if (reply.what==BODY) {
                            byte[] frame=data.getByteArray("frame");
                            BodyState.frame(ready && frame!=null && frame.length==5768 ? frame : null);
                            return;
                        }
                        if (reply.what==HEAD_REQUEST || reply.what==MOTION_REQUEST) {
                            long stamp=data.getLong("time",0);
                            if (remote==null || reply.arg1<=0 || stamp<=0 || !remote.equals(reply.replyTo)) return;
                            boolean body=reply.what==MOTION_REQUEST;
                            byte[] head=body?BodyState.motion(stamp):BodyState.head(stamp);
                            Message result=Message.obtain(null,body?MOTION_REPLY:HEAD_REPLY,reply.arg1,0);
                            Bundle snapshot=new Bundle();
                            snapshot.putInt("protocol",PROTOCOL);
                            snapshot.putByteArray("head",head);
                            result.setData(snapshot);
                            try { remote.send(result); }
                            catch (RemoteException unavailable) { close(); }
                            return;
                        }
                        if (reply.what!=STATUS || reply.arg1 < -3 || reply.arg1 > 2 || reply.arg2 < 0 ||
                                reply.arg2 > Math.max(0,reply.arg1)) return;
                        int[] ids = data.getIntArray("connected_ids");
                        if (ids == null || ids.length > 12) return;
                        int previous = 0;
                        for (int id : ids) {
                            if (id <= previous || id > 31) return;
                            previous = id;
                        }
                        ready=reply.arg1==2 && reply.arg2==2 && ids.length==2 && data.getInt("wear",0)==1;
                        if (!ready || !Arrays.equals(connected,ids)) BodyState.frame(null);
                        BodyState.publish(ids);
                        if (state != reply.arg1 || samples != reply.arg2 || !Arrays.equals(connected,ids))
                            Log.i(TAG, "DK VR transport=" + reply.arg1 + " fresh=" + reply.arg2
                                    + " connected=" + ids.length);
                        state = reply.arg1;
                        samples = reply.arg2;
                        connected = ids;
                    } catch (RuntimeException invalid) { return; }
                }
            };
            Message msg = Message.obtain(null, REQUEST);
            msg.arg1 = PROTOCOL;
            msg.replyTo = new Messenger(receiver);
            try {
                remote.send(msg);
                Log.i(TAG, "DK VR requested");
            } catch (RemoteException | RuntimeException e) {
                Log.w(TAG, "DK VR unavailable");
                close();
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            receiver = null;
            remote=null;
            if (link == this) {
                BodyState.publish(null);
                Log.w(TAG, "DK VR disconnected");
            }
        }
        @Override public void onBindingDied(ComponentName name) { close(); }
        @Override public void onNullBinding(ComponentName name) { close(); }
        void close() {
            if (link != this) return;
            link = null;
            receiver = null;
            remote=null;
            BodyState.publish(null);
            try { game.unbindService(this); }
            catch (IllegalArgumentException | SecurityException ignored) {}
        }
    }

    @Override public void onActivityStarted(Activity game) {
        if (link != null || game.isFinishing() || game.isDestroyed()) return;
        try {
            PackageManager pm = game.getPackageManager();
            if (pm.checkSignatures(game.getPackageName(), SWIFT) != PackageManager.SIGNATURE_MATCH) {
                Log.w(TAG, "DK VR unavailable");
                return;
            }
            int uid = pm.getPackageUid(SWIFT, 0);
            Link pending = new Link(game, uid);
            link = pending;
            if (!game.bindService(new Intent().setComponent(SERVICE), pending, Context.BIND_AUTO_CREATE)) {
                Log.w(TAG, "DK VR unavailable");
                pending.close();
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            if (link != null) link.close();
            Log.w(TAG, "DK VR unavailable");
        }
    }

    @Override public void onActivityStopped(Activity game) {
        if (link != null && link.game == game) {
            link.close();
            Log.i(TAG, "DK VR released");
        }
    }
    @Override public void onActivityDestroyed(Activity game) {
        onActivityStopped(game);
        game.unregisterActivityLifecycleCallbacks(this);
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityResumed(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
