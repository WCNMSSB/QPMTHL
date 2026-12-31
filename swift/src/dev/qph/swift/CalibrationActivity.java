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
import com.pvr.swift.utils.SwiftUtils;
import com.pvr.swift.xr.VSTPanel;

/** Internal hybrid Activity, reachable only from the accepted stock SwiftReceiver paths. */
public final class CalibrationActivity extends Activity {
    private static final String TAG="QPH-Cal";
    private static final String ACTION="com.pvr.swift.CALIBRATE", VR="com.oculus.intent.category.VR";
    private static final CalibrationRequest.Queue queue=new CalibrationRequest.Queue();
    private static volatile CalibrationActivity current;
    private final CalibrationRequest.Pitch angles=new CalibrationRequest.Pitch();
    private CalibrationRequest request;
    private CalibrationViews panels;
    private VSTPanel stock;
    private boolean worker, resumed, stopping, started;
    private volatile boolean cancelled, stockClosed;

    static void launch(Application app,CalibrationRequest request) {
        if (app==null || current!=null) return;
        int id=queue.offer(request,SystemClock.elapsedRealtime());
        if (id==0) return;
        try {
            Intent intent=new Intent(app,CalibrationActivity.class).setAction(ACTION)
                    .addCategory(VR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("request",id);
            app.startActivity(intent);
            Log.i(TAG,"request");
        } catch (RuntimeException failure) {
            queue.consume(id,SystemClock.elapsedRealtime());
            Log.w(TAG,"launch_failed");
            Platform.message("无法打开 Quest VR 校准，请检查追踪器组件是否已更新");
        }
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent i=getIntent();
        if (current==null && state==null && i!=null && ACTION.equals(i.getAction()) && i.hasCategory(VR))
            request=queue.consume(i.getIntExtra("request",0),SystemClock.elapsedRealtime());
        if (request==null || !connected()) {
            finish();
            return;
        }
        current=this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        panels=new CalibrationViews(this);
        setContentView(panels);
        Log.i(TAG,"activity");
    }
    private boolean connected() {
        try {
            if (SwiftUtils.INSTANCE.getCalibrationErrorCode()==0) return true;
        } catch (RuntimeException | LinkageError failure) {
            Log.w(TAG,"check_failed");
        }
        Log.i(TAG,"device_check_failed");
        return false;
    }
    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        if (current!=this || worker || stopping || isFinishing()) return;
        worker=true;
        new Thread(()->{
            boolean ok=false;
            try {
                System.loadLibrary("qph_calibration");
                ok=runSession();
            } catch (RuntimeException | LinkageError error) {
                Log.e(TAG,"runtime_failed "+error.getClass().getSimpleName());
            } finally {
                boolean completed=ok;
                Platform.handler().post(()->ended(completed));
            }
        },"SwiftOpenXR").start();
    }
    // Each blocking XR call stays off the UI thread. The Java owner stays live for
    // the duration of this call. No native handle can escape into a later session.
    private native boolean runSession();
    private boolean shouldStop() { return cancelled; }
    private void tracking(double degrees) { angles.publish(degrees,SystemClock.elapsedRealtime()); }
    private CalibrationViews.Frame pull(int slot) { return panels.pull(slot); }
    private void recycle(int slot,android.graphics.Bitmap bitmap) { panels.recycle(slot,bitmap); }
    private void pointer(int revision,int action,float u,float v) {
        long captured=angles.generation(), sent=SystemClock.elapsedRealtime();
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
            if (!active() || stock!=null) return;
            if (!connected()) {
                stop(false);
                return;
            }
            if (!angles.fresh(captured,SystemClock.elapsedRealtime())) {
                stop(true);
                return;
            }
            try {
                stock=VSTPanel.getInstance();
                request.show(stock);
            } catch (RuntimeException | LinkageError error) {
                Log.e(TAG,"panel_failed "+error.getClass().getSimpleName());
                stop(true);
            }
        });
    }
    private boolean active() {
        return current==this && resumed && !stopping && !cancelled && !isFinishing();
    }

    static void shown() {
        CalibrationActivity owner=current;
        if (owner==null || !owner.active() || owner.stock==null)
            throw new IllegalStateException("VST started outside its XR session");
        owner.started=true;
        Log.i(TAG,"stock_panel");
    }
    static void closed() {
        CalibrationActivity owner=current;
        if (owner==null) return;
        // May be called from a real SDK disconnect callback, inside synchronized hideVST.
        owner.stockClosed=true;
        owner.cancelled=true;
        Platform.handler().post(()->owner.stop(false));
    }
    static double pitch() {
        CalibrationActivity owner=current;
        return owner==null || owner.cancelled ? Double.NaN : owner.angles.read(SystemClock.elapsedRealtime());
    }
    static void panel(View view,int flags) {
        CalibrationActivity owner=current;
        if (owner==null || view==null) return;
        owner.runOnUiThread(()->{
            if (!owner.active() || !owner.started) return;
            try {
                owner.panels.update(view,flags);
            } catch (RuntimeException failure) {
                Log.e(TAG,"view_failed "+failure.getClass().getSimpleName());
                owner.stop(true);
            }
        });
    }
    void drawingFailed() { stop(true); }
    @Override public void onBackPressed() { stop(false); }
    @Override protected void onPause() {
        resumed=false;
        if (current==this) stop(false);
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (current==this) stop(false);
        super.onDestroy();
    }
    private void stop(boolean failed) {
        if (stopping || current!=this) return;
        stopping=true;
        cancelled=true;
        if (stock!=null && !stockClosed) {
            try {
                stock.hideVST(failed ? 0 : 2);
            } catch (RuntimeException | LinkageError error) {
                Log.w(TAG,"cleanup_failed "+error.getClass().getSimpleName());
            }
        }
        panels.dispose();
        if (failed) Platform.message("Quest 透视校准不可用，请检查头显追踪、地面和透视后重试");
        if (!isFinishing()) finish();
        if (!worker) current=null;
    }
    private void ended(boolean ok) {
        worker=false;
        stop(!ok && !cancelled);
        if (current==this) current=null;
        Log.i(TAG,"closed");
    }
}
