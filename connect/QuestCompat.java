package dev.qph.connect;

import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import java.util.Collections;
import java.util.List;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.widget.Toast;
import java.util.UUID;

/** Only invoked from the repackaged Connect APK. No framework or process hooks. */
public final class QuestCompat {
    private static final String TAG = "Q3Connect";
    private static final String SWIFT_PACKAGE = "com.pvr.swift";
    private static final String SWIFT_ACTIVITY = "com.pvr.swift.MainActivity";

    private QuestCompat() {}

    public static void watchVr(android.app.Activity game) {
        DkSession.install(game);
    }

    // The two original model-specific feature checks have an explicit null path.
    public static String noPicoSerial() { return null; }

    // The UI's DeviceInfo uses an app-local, resettable installation identifier.
    public static synchronized String installationId(Context app) {
        SharedPreferences prefs = app.getSharedPreferences("quest_connect", Context.MODE_PRIVATE);
        String id = prefs.getString("install_id", null);
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString("install_id", id).apply();
        }
        return id;
    }

    public static String deviceProperty(String key, String fallback) {
        if ("pxr.vendorhw.product.model".equals(key)) return Build.MODEL;
        if ("ro.pvr.internal.version".equals(key)) return Build.VERSION.RELEASE;
        return fallback;
    }

    // Only the streaming service's product label. DeviceInfo.setName still
    // reads the headset model, and the installation ID stays the same.
    public static String streamProduct(String key, String fallback) {
        if ("pxr.vendorhw.product.model".equals(key)) {
            Log.d(TAG, "Stream product profile PICO 4 Ultra");
            return "PICO 4 Ultra";
        }
        return deviceProperty(key, fallback);
    }

    // Channel statistics are optional. Android may deny Wi-Fi scans even on a connected LAN.
    public static List<ScanResult> getScanResults(WifiManager wifi) {
        if (wifi != null) try {
            List<ScanResult> scans = wifi.getScanResults();
            if (scans != null) return scans;
        } catch (SecurityException denied) {
            Log.d(TAG, "Wi-Fi channel statistics unavailable");
        }
        return Collections.emptyList();
    }

    @SuppressWarnings("deprecation")
    public static boolean startScan(WifiManager wifi) {
        try {
            return wifi != null && wifi.startScan();
        } catch (SecurityException denied) {
            return false;
        }
    }

    public static Intent registerLocal(Context context, BroadcastReceiver receiver, IntentFilter filter) {
        return registerLocal(context, receiver, filter, null, null);
    }

    public static Intent registerLocal(Context context, BroadcastReceiver receiver, IntentFilter filter,
            String permission, Handler handler) {
        if (Build.VERSION.SDK_INT >= 33) {
            return context.registerReceiver(receiver, filter, permission, handler, Context.RECEIVER_NOT_EXPORTED);
        }
        return context.registerReceiver(receiver, filter, permission, handler);
    }

    public static void steamRequestResult(int code) {
        Log.i(TAG, "PssAPi.startSteamVR returned " + code);
    }

    // Keep the original explicit component, action, display options and task flags.
    public static void startGame(Service service, Intent intent, Bundle options) {
        intent.addCategory("com.oculus.intent.category.VR");
        Log.i(TAG, "Starting StreamingGameActivity");
        service.startActivity(intent, options);
    }

    // Trace both stock routes without emitting PC data, Intent extras or user identifiers.
    public static void swiftRequest() {
        Log.i(TAG, "Swift calibration callback");
    }

    public static void swiftPackage(boolean visible) {
        Log.i(TAG, visible ? "Swift package visible" : "Swift package missing");
    }

    public static void swiftPrompt() {
        Log.i(TAG, "Swift prompt resumed");
    }

    public static void swiftCancelled() {
        Log.i(TAG, "Swift prompt cancelled");
    }

    // Only reached from the confirmation button. Never auto-pair or issue a shell command.
    public static void openSwift(Context context, int mode) {
        Log.i(TAG, "Swift prompt confirmed");
        launchSwift(context,context.getPackageName(),mode);
    }

    // startBodyCalibrateApp retains the original prompt/direct branch. The
    // direct branch must not introduce an additional confirmation window.
    public static void launchSwift(Context context, String caller, int mode) {
        Intent intent = new Intent().setClassName(SWIFT_PACKAGE, SWIFT_ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("enter_mode", mode)
                .putExtra("enter_flag", caller)
                .putExtra("enter_app_name", caller)
                .putExtra("dev.qph.connect.DK_CALIBRATION", mode==1);
        Log.i(TAG, "Swift calibration launch");
        try {
            context.startActivity(intent);
            Log.i(TAG, "Swift launch returned");
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "Swift is unavailable");
            Toast.makeText(context, "无法打开体感追踪器，请检查是否已安装并启用。", Toast.LENGTH_LONG).show();
        }
    }
}
