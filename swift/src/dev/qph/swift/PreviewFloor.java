package dev.qph.swift;

import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import com.pvr.swift.profile.SwiftV2Event;
import com.pvr.swift.sdk.SwiftAdapter;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** Main thread only. A stock ready callback may precede resume or the first XR sample. */
final class PreviewFloor {
    interface Source {
        long readFloor(float[] height);
    }

    // Binding outlives a pause, but must not retain a destroyed player or window.
    private static final WeakHashMap<View,PreviewFloor> bindings=new WeakHashMap<>();
    private final WeakReference<TextView> target;
    private final String normal,warning;
    private SwiftV2Event pending;
    private boolean showingWarning;

    private PreviewFloor(TextView tips,int resource,SwiftV2Event event) {
        target=new WeakReference<>(tips);
        normal=tips.getText().toString();
        warning=tips.getResources().getString(resource);
        pending=event;
    }
    static void bind(View player,TextView tips,int resource,SwiftV2Event event) {
        if (player==null) return;
        if (tips==null) bindings.remove(player);
        else bindings.put(player,new PreviewFloor(tips,resource,event));
    }
    static void refresh(View player,Source source,float[] sample) {
        PreviewFloor binding=bindings.get(player);
        if (binding==null) return;
        TextView tips=binding.target.get();
        if (tips==null) {
            bindings.remove(player);
            return;
        }
        float delta=source!=null && tips.isAttachedToWindow() && tips.isShown()
                ? difference(source,sample) : Float.NaN;
        boolean ready=Float.isFinite(delta);
        boolean abnormal=ready && Math.abs(delta)>0.10f;
        if (abnormal!=binding.showingWarning) {
            tips.setText(abnormal ? binding.warning : binding.normal);
            binding.showingWarning=abnormal;
        }
        // Exactly the event already created by Swift, once per model load.
        // Never send an assumed ground, a missing foot or an invalid delta.
        if (ready && binding.pending!=null) {
            SwiftV2Event event=binding.pending;
            binding.pending=null;
            try {
                event.addEventParam("height_diff",100f*delta)
                     .addEventParam("is_abnormal",abnormal ? 1 : 0).report();
            } catch (RuntimeException | LinkageError unavailable) {
                Log.w("QPH-Preview","floor_event_unavailable");
            }
        }
    }
    static float difference(Source source,float[] sample) {
        try {
            long start=SystemClock.elapsedRealtimeNanos();
            long generation=source.readFloor(sample);
            if (generation==0 || !Float.isFinite(sample[0])) return Float.NaN;
            float foot=SwiftAdapter.getAdapter().getFootPositionY();
            // The original JNI returns -10 m when the tracking client is absent.
            // A concurrent recenter, loss or release cancels the pair of reads.
            if (!Float.isFinite(foot) || foot==-10f || generation!=source.readFloor(sample)
                    || SystemClock.elapsedRealtimeNanos()-start>=80000000L) return Float.NaN;
            float delta=foot-sample[0];
            return Float.isFinite(100f*delta) ? delta : Float.NaN;
        } catch (RuntimeException | LinkageError unavailable) {
            return Float.NaN;
        }
    }
}
