package dev.qph.swift;

import android.app.Activity;
import android.util.Log;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Optional XR_MND_headless source for the ordinary V1 dialog. The same worker
 * owns the XR handles, polls events and locates the head at the requested time. */
final class DkWindowHead implements DkPipeline.HeadSource {
    private static final AtomicLong sequence=new AtomicLong();
    private static final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(1),task->{
                Thread thread=new Thread(task,"SwiftDkWindowXR");
                thread.setDaemon(true);
                return thread;
            });
    private final long lease=sequence.incrementAndGet();
    private final ArrayBlockingQueue<Runnable> pending=new ArrayBlockingQueue<>(32);
    private volatile boolean ended,active;

    private DkWindowHead() {}
    static DkWindowHead open(Activity activity) {
        DkWindowHead source=new DkWindowHead();
        try {
            if (activity==null || activity.isFinishing() || activity.isDestroyed()) source.close();
            else worker.execute(()->source.run(activity));
        } catch (RuntimeException unavailable) { source.close(); }
        return source;
    }
    private void run(Activity activity) {
        try {
            if (ended) return;
            System.loadLibrary("qph_calibration");
            if (!ended) runSession(activity,lease);
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("QPH-Cal","window_head_unavailable");
        } finally { close(); }
    }
    boolean failed() { return ended; }
    void close() {
        ended=true;
        drain();
    }
    private void drain() {
        // Bound the work before returning to the XR event queue. On close no
        // new work is admitted and a racing producer checks ended again.
        for (int left=pending.size();left>0;--left) {
            Runnable task=pending.poll();
            if (task==null) break;
            task.run();
        }
    }
    @Override public void request(long stamp,Consumer<byte[]> reply) {
        if (ended || !active || stamp<=0) { reply.accept(null); return; }
        Runnable task=()->{
            byte[] result=null;
            if (!ended && active) try { result=locateHead(lease,stamp); }
            catch (RuntimeException | LinkageError unavailable) { ended=true; }
            reply.accept(ended?null:result);
        };
        if (!pending.offer(task) || (ended && pending.remove(task))) reply.accept(null);
    }
    // Called by runSession after processing runtime state and recenter events.
    private boolean pump(boolean running) {
        active=running;
        drain();
        return !ended;
    }
    private native void runSession(Activity activity,long lease);
    private static native byte[] locateHead(long lease,long stamp);
}
