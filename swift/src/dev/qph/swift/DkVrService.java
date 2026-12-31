package dev.qph.swift;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import java.util.Arrays;
import java.util.HashMap;
import java.util.function.Consumer;

/**
 * A bound-only service in the process that owns the existing V1 GATT links.
 * A foreground Connect client can request the active mode, never pairing or
 * changes to the stored switch. Only connection status and verified
 * joint frames leave the app. No raw IMU or factory data cross the binding.
 */
public final class DkVrService extends Service {
    private static final String CONNECT = "com.picovr.picostreamassistant";
    private static final int REQUEST = 1, STATUS = 2, HEAD_REQUEST = 3, HEAD_REPLY = 4,
            MOTION_REQUEST=5, MOTION_REPLY=6, BODY=7, PROTOCOL=4;
    private Messenger endpoint, client;
    private Handler inbound;
    private int last = Integer.MIN_VALUE;
    private int lastSamples;
    private int[] lastIds;
    private Peripheral owner;
    private boolean lastReady;
    private DkPipeline.MotionSource motion;
    private int headSequence;
    private final HashMap<Integer,PendingHead> heads=new HashMap<>();
    private final class PendingHead implements Runnable {
        final int sequence,kind;
        final Consumer<byte[]> reply;
        PendingHead(int id,int type,Consumer<byte[]> result) { sequence=id; kind=type; reply=result; }
        @Override public void run() {
            if (inbound!=null) inbound.removeCallbacks(this);
            if (heads.remove(sequence)==this) reply.accept(null);
        }
    }

    private void requestHead(long time,Consumer<byte[]> reply) { request(HEAD_REQUEST,time,reply); }
    private void request(int kind,long time,Consumer<byte[]> reply) {
        if (client==null || inbound==null || heads.size()>=32) { reply.accept(null); return; }
        if (++headSequence<=0) headSequence=1;
        PendingHead pending=new PendingHead(headSequence,kind,reply);
        heads.put(pending.sequence,pending);
        inbound.postDelayed(pending,100);
        Message request=Message.obtain(null,kind,pending.sequence,0);
        Bundle data=new Bundle();
        data.putInt("protocol",PROTOCOL);
        data.putLong("time",time);
        request.setData(data);
        request.replyTo=endpoint;
        try { client.send(request); }
        catch (RemoteException | RuntimeException unavailable) { pending.run(); }
    }
    private final Runnable heartbeat = () -> {
        last = Integer.MIN_VALUE;
        report();
    };

    private boolean fromConnect(int uid) {
        try {
            PackageManager pm = getPackageManager();
            return uid == pm.getPackageUid(CONNECT, 0)
                    && pm.checkSignatures(getPackageName(), CONNECT) == PackageManager.SIGNATURE_MATCH;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    @Override public IBinder onBind(Intent intent) {
        if (endpoint == null) {
            inbound = new Handler(Looper.getMainLooper()) {
                @Override public void handleMessage(Message msg) {
                    if (inbound!=this || !fromConnect(msg.sendingUid)) return;
                    if (msg.what==HEAD_REPLY || msg.what==MOTION_REPLY) {
                        PendingHead pending=heads.remove(msg.arg1);
                        if (pending==null) return;
                        inbound.removeCallbacks(pending);
                        byte[] head=null;
                        try {
                            Bundle data=msg.peekData();
                            if (data!=null && data.getInt("protocol",0)==PROTOCOL && msg.what==pending.kind+1)
                                head=data.getByteArray("head");
                        } catch (RuntimeException malformed) { /* Complete as missing. */ }
                        int length=pending.kind==HEAD_REQUEST?72:DkPipeline.MOTION_BYTES;
                        pending.reply.accept(head!=null && head.length==length?head:null);
                        return;
                    }
                    if (msg.what!=REQUEST || msg.arg1!=PROTOCOL || msg.replyTo==null) return;
                    Peripheral p = Platform.dk();
                    if (p == null) return;
                    if (client!=null) release();
                    client = msg.replyTo;
                    last = Integer.MIN_VALUE;
                    owner = p;
                    p.heads(DkVrService.this::requestHead);
                    Handler handler=this;
                    motion=new DkPipeline.MotionSource() {
                        public void request(long time,Consumer<byte[]> reply) {
                            if (motion!=this || !p.bodyReady()) { reply.accept(null); return; }
                            DkVrService.this.request(MOTION_REQUEST,time,reply);
                        }
                        public void later(Runnable task,long millis) {
                            handler.postDelayed(()->{
                                if (motion==this && inbound==handler && owner==p && p.bodyReady()) task.run();
                            },millis);
                        }
                        public void solved(byte[] frame) {
                            handler.post(()->{
                                if (motion!=this || inbound!=handler || owner!=p || !p.bodyReady()) return;
                                report();
                                if (client==null || motion!=this) return;
                                Message result=Message.obtain(null,BODY);
                                Bundle data=new Bundle();
                                data.putInt("protocol",PROTOCOL);
                                data.putByteArray("frame",frame);
                                result.setData(data);
                                try { client.send(result); }
                                catch (RemoteException | RuntimeException unavailable) { release(); }
                            });
                        }
                    };
                    p.motion(motion);
                    p.stream(DkVrService.this::report);
                }
            };
            endpoint = new Messenger(inbound);
        }
        return endpoint.getBinder();
    }

    private void report() {
        if (client == null || owner == null) return;
        int state = owner.streamState();
        int samples = state > 0 ? Math.min(state, owner.streamSamples()) : 0;
        int[] ids = owner.streamIds();
        boolean ready=owner.bodyReady();
        if (state == last && samples == lastSamples && Arrays.equals(ids,lastIds) && ready==lastReady) return;
        lastReady=ready;
        last = state;
        lastSamples = samples;
        lastIds = ids;
        try {
            Message reply = Message.obtain(null, STATUS, state, samples);
            Bundle data = new Bundle();
            data.putInt("protocol",PROTOCOL);
            data.putIntArray("connected_ids",ids);
            data.putInt("wear",ready?1:0);
            reply.setData(data);
            client.send(reply);
            inbound.removeCallbacks(heartbeat);
            inbound.postDelayed(heartbeat,1000);
        } catch (RemoteException | RuntimeException unavailable) {
            Log.w(Platform.TAG, "DK VR client unavailable");
            release();
        }
    }

    private void release() {
        if (inbound != null) inbound.removeCallbacks(heartbeat);
        for (PendingHead pending:heads.values()) {
            if (inbound!=null) inbound.removeCallbacks(pending);
            pending.reply.accept(null);
        }
        heads.clear();
        Peripheral p = owner;
        motion=null;
        owner = null;
        client = null;
        if (p != null) { p.motion(null); p.heads(null); p.stream(null); }
    }

    @Override public boolean onUnbind(Intent intent) {
        release();
        inbound = null;
        endpoint = null;
        return false;
    }

    @Override public void onDestroy() {
        release();
        inbound = null;
        endpoint = null;
        super.onDestroy();
    }
}
