package dev.qph.swift;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.util.Log;

/** Keeps the existing in-process GATT owners alive only for opted-in, bonded DKs. */
public final class DkReconnectService extends Service {
    private static final String CHANNEL = "qph_dk_connection";
    private static final int NOTICE = 1031;
    private static boolean requested;

    public static final class ResumeReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !(Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                    || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))) return;
            Peripheral p = Platform.dk();
            if (p != null) sync(context, p.wantsBackground());
        }
    }

    // All entry points run on the main looper. Foreground denial never blocks
    // connections from the open setup page or the bound Connect VR session.
    static void sync(Context context, boolean wanted) {
        if (requested == wanted) return;
        Intent intent = new Intent(context, DkReconnectService.class);
        try {
            if (wanted) requested = context.startForegroundService(intent) != null;
            else {
                requested = false;
                context.stopService(intent);
            }
        } catch (RuntimeException denied) {
            requested = false;
            Log.w(Platform.TAG, "DK background service unavailable");
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Peripheral p = Platform.dk();
        if (p == null || !p.wantsBackground()) return finish(startId);
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) return finish(startId);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "1.0 追踪器连接", NotificationManager.IMPORTANCE_LOW));
            Intent open = new Intent().setClassName(this, "com.pvr.swift.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Notification notification = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(getApplicationInfo().icon)
                    .setContentTitle("PICO 体感追踪器 · Q3")
                    .setContentText("已开启 1.0 自动回连，可在开发版设置中关闭全局追踪")
                    .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                    .setOngoing(true).setOnlyAlertOnce(true).build();
            startForeground(NOTICE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (RuntimeException denied) {
            Log.w(Platform.TAG, "DK foreground notification unavailable");
            return finish(startId);
        }
        requested = true;
        p.resumeBackground();
        return START_STICKY;
    }

    private int finish(int id) {
        requested = false;
        stopSelf(id);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        requested = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
