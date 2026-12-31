package dev.qph.swift;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import com.pvr.swift.sdk.SwiftAdapter;
import com.pvr.swift.utils.SwiftUtils;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Windowed V2 preview only. No Activity launches, frame submissions or XR overlays. */
final class PreviewSession implements Runnable,PreviewFloor.Source,View.OnAttachStateChangeListener,
        ViewTreeObserver.OnWindowFocusChangeListener {
    private static final String TAG="QPH-Preview";
    private static final ExecutorService worker=Executors.newSingleThreadExecutor(r->new Thread(r,"SwiftPreviewXR"));
    private static PreviewSession current;
    private final View player;
    private final Activity activity;
    private final Rect visible=new Rect();
    private final float[] floor=new float[1];
    private long lease;
    private boolean failed;
    private static native long acquire();
    private static native long peekFloor(long lease,float[] height);
    private static native void sample(Activity activity,long lease);
    private static native void release(long lease);

    private PreviewSession(View view,Activity host) { player=view; activity=host; }
    @Override public long readFloor(float[] height) {
        return current==this && lease!=0 ? peekFloor(lease,height) : 0;
    }
    static float difference(View player) {
        PreviewSession owner=current;
        if (owner!=null && owner.player==player && owner.lease!=0) try {
            if (owner.valid()) return PreviewFloor.difference(owner,owner.floor);
        } catch (RuntimeException | LinkageError unavailable) {
            // A click must still reach the stock settings action.
        }
        return Float.NaN;
    }
    static void resume(View view) {
        if (current!=null) pause(current.player);
        if (view==null) return;
        Context context=view.getContext();
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            Context inner=((ContextWrapper)context).getBaseContext();
            if (context==inner) return;
            context=inner;
        }
        if (!(context instanceof Activity)) return;
        PreviewSession owner=new PreviewSession(view,(Activity)context);
        current=owner;
        view.addOnAttachStateChangeListener(owner);
        if (view.isAttachedToWindow()) owner.onViewAttachedToWindow(view);
    }
    static void pause(View view) {
        PreviewSession owner=current;
        if (owner==null || owner.player!=view) return;
        current=null;
        view.removeOnAttachStateChangeListener(owner);
        owner.onViewDetachedFromWindow(view);
    }
    private void stop() {
        if (lease!=0) {
            release(lease);
            lease=0;
        }
        PreviewFloor.refresh(player,null,floor);
    }
    @Override public void onViewAttachedToWindow(View view) {
        view.getViewTreeObserver().addOnWindowFocusChangeListener(this);
        onWindowFocusChanged(view.hasWindowFocus());
    }
    @Override public void onViewDetachedFromWindow(View view) {
        if (view.getViewTreeObserver().isAlive())
            view.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
        Platform.handler().removeCallbacks(this);
        stop();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        Platform.handler().removeCallbacks(this);
        if (focus && current==this) Platform.handler().post(this);
        else stop();
    }
    private boolean valid() {
        return !activity.isFinishing() && !activity.isDestroyed() && player.isAttachedToWindow() &&
                player.hasWindowFocus() && player.isShown() && player.getGlobalVisibleRect(visible) &&
                activity.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)==
                        android.content.pm.PackageManager.PERMISSION_GRANTED &&
                SwiftAdapter.getAdapter().getSwiftCalibState()==1 &&
                SwiftUtils.INSTANCE.getCalibrationErrorCode()==0;
    }
    @Override public void run() {
        if (current!=this || failed) return;
        try {
            if (!valid()) stop();
            else if (lease==0) {
                System.loadLibrary("qphposes");
                long id=acquire();
                lease=id;
                worker.execute(()->{
                    try { sample(activity,id); }
                    catch (RuntimeException | LinkageError unavailable) { Log.w(TAG,"runtime_failed"); }
                    finally {
                        Platform.handler().post(()->{
                            if (lease==id) {
                                failed=true;
                                stop();
                            }
                        });
                    }
                });
            }
            if (lease!=0) PreviewFloor.refresh(player,this,floor);
            Platform.handler().postDelayed(this,250);
        } catch (RuntimeException | LinkageError unavailable) {
            failed=true;
            stop();
            Log.w(TAG,"unavailable");
        }
    }
}
