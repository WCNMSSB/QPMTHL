package dev.qph.swift;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.PowerManager;
import android.util.Log;

/** Translate PICO's powerlevel read and the Swift service's observer to Android power saver. */
final class SwiftPower extends BroadcastReceiver {
    // SwiftRepo permits discovery only in mode 1. Do not report unknown as normal.
    static int mode(Context context) {
        if (context==null) return -1;
        try {
            PowerManager power=context.getSystemService(PowerManager.class);
            if (power!=null) return power.isPowerSaveMode() ? 0 : 1;
        } catch (SecurityException | IllegalStateException unavailable) {
            Log.w(Platform.TAG,"Power saver status unavailable");
        }
        return -1;
    }

    // SwiftService is a singleton within :service. Ignore stale lifecycle callbacks
    // and never keep a destroyed service alive via the Application's receiver.
    private static SwiftPower current;
    private final Context context;
    private final ContentObserver observer;
    private int previous;

    private SwiftPower(Context context,ContentObserver observer) {
        this.context=context;
        this.observer=observer;
        previous=mode(context);
    }

    static synchronized void observe(Context context,ContentObserver observer) {
        if (context==null || observer==null) return;
        if (current!=null) {
            if (current.observer==observer) return;
            release(current.observer);
        }
        SwiftPower receiver=new SwiftPower(context,observer);
        try {
            context.registerReceiver(receiver,new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
            current=receiver;
        } catch (SecurityException | IllegalStateException unavailable) {
            Log.w(Platform.TAG,"Power saver observer unavailable");
        }
    }

    static synchronized void release(ContentObserver observer) {
        SwiftPower old=current;
        if (old==null || old.observer!=observer) return;
        current=null;
        try {
            old.context.unregisterReceiver(old);
        } catch (IllegalArgumentException | SecurityException | IllegalStateException unavailable) {
            Log.w(Platform.TAG,"Power saver observer already released");
        }
    }

    @Override public void onReceive(Context ignored,Intent intent) {
        if (intent==null || !PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(intent.getAction())) return;
        synchronized (SwiftPower.class) {
            if (this!=current) return;
            int next=mode(context);
            if (next==previous || next<0) return;
            previous=next;
            observer.dispatchChange(false,(android.net.Uri)null);
        }
    }
}
