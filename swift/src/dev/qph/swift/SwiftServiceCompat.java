package dev.qph.swift;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Only the private service in this APK can replace a PUI persistent binding. */
final class SwiftServiceCompat {
    private static final String SERVICE = "com.pvr.swift.service.SwiftService";

    private static boolean own(Context context, ComponentName name) {
        return context != null && name != null && SERVICE.equals(name.getClassName())
                && context.getPackageName().equals(name.getPackageName());
    }

    static ComponentName start(Context context, Intent intent, boolean supported) {
        if (!supported || intent == null || !own(context, intent.getComponent())) return null;
        try {
            // Keep the original flag and environment extras, especially flag=1
            // from SwiftActivity.onStart. Android owns the service lifetime.
            return context.startService(intent);
        } catch (SecurityException | IllegalStateException refused) {
            Log.w(Platform.TAG, "SwiftService start denied by Android");
            return null;
        }
    }

    static void release(Context context, ComponentName name) {
        if (!own(context, name)) return;
        try {
            context.stopService(new Intent().setComponent(name));
        } catch (SecurityException | IllegalStateException refused) {
            Log.w(Platform.TAG, "SwiftService stop denied by Android");
        }
    }

    private SwiftServiceCompat() {}
}
