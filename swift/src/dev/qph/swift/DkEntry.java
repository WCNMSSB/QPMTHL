package dev.qph.swift;

import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/** Forward one explicit Connect request through the V1 screen's own button
 * handler. Never skip privacy, select a tracker or press the standing button. */
final class DkEntry {
    private static final String REQUEST="dev.qph.connect.DK_CALIBRATION";
    private static final String CALLER="com.picovr.picostreamassistant";
    private static long generation;

    private static WeakReference<Intent> pending=new WeakReference<>(null);
    private static long deadline;

    static void cancel() {
        ++generation;
        Intent intent=pending.get();
        if (intent!=null) intent.removeExtra(REQUEST);
        pending.clear();
    }

    static void resumed(Object fragment) {
        if (fragment==null || Platform.homeVersion()!=1) return;
        try {
            Class<?> type=fragment.getClass();
            if (!type.getName().equals("com.pvr.swift.fragment.ConnectFragment")) return;
            Method getActivity=type.getMethod("getActivity");
            Activity activity=(Activity)getActivity.invoke(fragment);
            if (activity==null) return;
            Intent intent=activity.getIntent();
            if (intent==null || !intent.getBooleanExtra(REQUEST,false) ||
                    !CALLER.equals(intent.getStringExtra("enter_flag")) ||
                    intent.getIntExtra("enter_mode",0)!=1) return;
            // Only consume the marker when the visible fragment can handle
            // it. A pause for a system prompt or fragment replacement must
            // not lose the request or restart its six-second deadline.
            if (pending.get()!=intent) {
                cancel();
                pending=new WeakReference<>(intent);
                deadline=SystemClock.elapsedRealtime()+6000;
            }
            if (DkCalibrationUi.showing()) { cancel(); return; }
            long token=++generation;
            Method visible=type.getMethod("isResumed");
            Method missing=type.getDeclaredMethod("needShowDialog");
            Method open=type.getDeclaredMethod("setUpCalibrate",int.class);
            missing.setAccessible(true);
            open.setAccessible(true);
            // A cold start may still be restoring both selected bonds. Wait
            // for the same readiness check used by the original click handler.
            Platform.handler().post(new Runnable() {
                @Override public void run() {
                    if (generation!=token || activity.isFinishing() || activity.isDestroyed() ||
                            activity.getIntent()!=intent || Platform.homeVersion()!=1) return;
                    if (DkCalibrationUi.showing()) { cancel(); return; }
                    try {
                        if (getActivity.invoke(fragment)!=activity) return;
                        boolean resumed=Boolean.TRUE.equals(visible.invoke(fragment));
                        boolean pair=Platform.dkCalibrationTarget(false);
                        boolean blocked=resumed && Boolean.TRUE.equals(missing.invoke(fragment));
                        if ((!resumed || !pair || blocked) && SystemClock.elapsedRealtime()<deadline) {
                            Platform.handler().postDelayed(this,200);
                            return;
                        }
                        cancel();
                        if (!resumed) return;
                        if (!pair && !blocked) {
                            Platform.message("请先连接两只追踪器，再点校准");
                            return;
                        }
                        open.invoke(fragment,0);
                        Log.i(Platform.TAG,"DK Connect calibration requested");
                    } catch (ReflectiveOperationException | RuntimeException unavailable) { failed(); }
                }
            });
        } catch (ReflectiveOperationException | RuntimeException unavailable) { failed(); }
    }
    private static void failed() {
        cancel();
        Log.w(Platform.TAG,"DK Connect entry unavailable");
        Platform.message("请在 1.0 主页点击校准");
    }
}
