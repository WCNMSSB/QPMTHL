package dev.qph.swift;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Displays the existing V1 calibration card and supplies its real XR head pose.
 * The card, manager and callbacks stay in the original application's main process.
 */
public final class DkCalibrationActivity extends Activity {
    private static final String TAG="QPH-DkCal", ACTION="dev.qph.swift.DK_CALIBRATE",
            VR="com.oculus.intent.category.VR";
    private static final ThreadPoolExecutor heads=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(32),task -> {
                Thread thread=new Thread(task,"SwiftDkHead");
                thread.setDaemon(true);
                return thread;
            });
    private static long sequence;
    private static Request pending;
    private static volatile DkCalibrationActivity current;

    private static final class Request {
        final long lease,expires;
        final View panel;
        final Runnable ready,closed,unavailable;
        Request(View view,Runnable started,Runnable finished,Runnable failed) {
            if (++sequence<=0) sequence=1;
            lease=sequence;
            expires=SystemClock.elapsedRealtime()+10000;
            panel=view; ready=started; closed=finished; unavailable=failed;
        }
    }

    private final CalibrationRequest.Pitch angles=new CalibrationRequest.Pitch();
    private Request request;
    private CalibrationViews panels;
    private boolean resumed,worker,stopping,shown,notified,failed,notifyOnStop;
    private volatile boolean cancelled;
    private volatile Object coordinates=new Object();

    // All ownership changes run on the application main looper. The native
    // locator and request worker validate the captured lease independently.
    static boolean launch(View panel,Runnable ready,Runnable closed,Runnable unavailable) {
        Application app=Platform.app();
        if (app==null || panel==null || current!=null || pending!=null) return false;
        Request item=new Request(panel,ready,closed,unavailable);
        pending=item;
        try {
            app.startActivity(new Intent(app,DkCalibrationActivity.class).setAction(ACTION)
                    .addCategory(VR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("lease",item.lease));
            Platform.handler().postDelayed(()->{
                if (pending==item) {
                    pending=null;
                    if (item.unavailable!=null) item.unavailable.run();
                }
            },10000);
            return true;
        } catch (RuntimeException refused) {
            if (pending==item) pending=null;
            Log.w(TAG,"launch_failed");
            return false;
        }
    }
    static boolean ownsCalibration() { return pending!=null || current!=null; }
    static boolean headReady() {
        DkCalibrationActivity owner=current;
        return owner!=null && owner.active() &&
                Double.isFinite(owner.angles.read(SystemClock.elapsedRealtime()));
    }
    static Object headToken() {
        DkCalibrationActivity owner=current;
        return owner!=null && headReady() ? owner.coordinates : null;
    }
    static void close() {
        pending=null;
        DkCalibrationActivity owner=current;
        if (owner!=null) owner.stop(false,false);
    }
    static void requestHead(long time,Consumer<byte[]> reply) {
        DkCalibrationActivity owner=current;
        if (owner==null || !owner.active() || owner.request==null) { reply.accept(null); return; }
        final long lease=owner.request.lease;
        try {
            heads.execute(()->{
                byte[] result=null;
                if (current==owner && !owner.cancelled) try { result=locateHead(lease,time); }
                catch (RuntimeException | LinkageError unavailable) { /* Complete as missing. */ }
                if (current!=owner || owner.cancelled) result=null;
                reply.accept(result);
            });
        } catch (RejectedExecutionException unavailable) { reply.accept(null); }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent=getIntent();
        Request item=pending;
        if (current==null && state==null && item!=null && intent!=null && ACTION.equals(intent.getAction()) &&
                intent.hasCategory(VR) && intent.getLongExtra("lease",0)==item.lease &&
                SystemClock.elapsedRealtime()<item.expires) {
            request=item;
            pending=null;
        }
        if (request==null) { finish(); return; }
        current=this;
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            panels=new CalibrationViews(this,()->stop(true,true));
            setContentView(panels);
            panels.update(request.panel,16);
            Log.i(TAG,"activity");
        } catch (RuntimeException unavailable) {
            Log.w(TAG,"view_failed");
            stop(true,true);
        }
    }
    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        if (!active() || worker) return;
        worker=true;
        try {
            new Thread(()->{
                boolean ok=false;
                try {
                    System.loadLibrary("qph_calibration");
                    ok=runSession(request.lease);
                } catch (RuntimeException | LinkageError unavailable) { Log.w(TAG,"runtime_failed"); }
                finally {
                    boolean completed=ok;
                    Platform.handler().post(()->ended(completed));
                }
            },"SwiftDkCalibrationXR").start();
        } catch (RuntimeException unavailable) {
            worker=false;
            stop(true,true);
        }
    }
    private native boolean runSession(long lease);
    private static native byte[] locateHead(long lease,long time);
    private boolean shouldStop() { return cancelled; }
    private void tracking(double degrees) {
        long now=SystemClock.elapsedRealtime();
        if (!Double.isFinite(degrees) || !Double.isFinite(angles.read(now))) coordinates=new Object();
        angles.publish(degrees,now);
    }
    private CalibrationViews.Frame pull(int slot) { return panels.pull(slot); }
    private void recycle(int slot,android.graphics.Bitmap pixels) { panels.recycle(slot,pixels); }
    private void pointer(int revision,int action,float u,float v) {
        long captured=angles.generation(),sent=SystemClock.elapsedRealtime();
        Platform.handler().post(()->{
            if (!active()) return;
            long now=SystemClock.elapsedRealtime();
            int accepted=now>=sent && now-sent<150 && angles.fresh(captured,now)
                    ? action : MotionEvent.ACTION_CANCEL;
            panels.pointer(revision,accepted,u,v);
        });
    }
    private void ready() {
        long captured=angles.generation();
        Platform.handler().post(()->{
            if (!active() || shown) return;
            if (!angles.fresh(captured,SystemClock.elapsedRealtime())) { stop(true,true); return; }
            shown=true;
            try { if (request.ready!=null) request.ready.run(); }
            catch (RuntimeException unavailable) { stop(true,true); }
        });
    }
    private boolean active() {
        return current==this && resumed && !stopping && !cancelled && !isFinishing();
    }
    @Override public void onBackPressed() { stop(false,true); }
    @Override protected void onPause() {
        resumed=false;
        if (current==this) stop(!shown,true);
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (current==this) stop(!shown,true);
        super.onDestroy();
    }
    private void stop(boolean failed,boolean notify) {
        if (stopping || current!=this) return;
        stopping=true;
        this.failed=failed;
        notifyOnStop=notify;
        cancelled=true;
        if (panels!=null) panels.dispose();
        if (!isFinishing()) finish();
        completeClose();
    }
    private void completeClose() {
        // Restore the stock window only after the XR worker has released its
        // session and all captured Views have been detached from this Activity.
        if (worker || !stopping || notified) return;
        notified=true;
        if (current==this) current=null;
        if (notifyOnStop && request!=null) {
            Runnable callback=failed ? request.unavailable : request.closed;
            try { if (callback!=null) callback.run(); }
            catch (RuntimeException unavailable) { Log.w(TAG,"cleanup_failed"); }
        }
    }
    private void ended(boolean ok) {
        worker=false;
        stop((!ok || !shown) && !cancelled,true);
        completeClose();
        Log.i(TAG,"closed");
    }
}
