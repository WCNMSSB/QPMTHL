package dev.qph.swift;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.Toast;
import android.util.Log;
import java.io.IOException;
import java.util.ArrayList;

/** Application-local Android facilities used by the unmodified Swift activities. */
public final class Platform implements Application.ActivityLifecycleCallbacks {
    static final String TAG="QPH-Swift";
    private static volatile Application app;
    private static volatile Peripheral peripheral;
    private static volatile int chosenHome;
    private boolean asked, probed;
    private static native String engineVersion();

    public static void init(Application value) {
        app=value;
        if (Application.getProcessName().equals(value.getPackageName())) {
            peripheral=new Peripheral(value);
            value.registerActivityLifecycleCallbacks(new Platform());
            Log.i(TAG,"PICO 4 Ultra UI "+puiVersion()+", retail receiver="+supports(2));
        }
    }
    public static Application app() { return app; }
    public static IBinder service(String name) {
        return "peripheral_service".equals(name) ? peripheral : null;
    }
    static Peripheral dk() { return peripheral; }
    public static void bindDkImage(android.widget.ImageView icon,String address,int state) {
        DkIdentify.bind(icon,state==BluetoothProfile.STATE_CONNECTED ? address : null);
    }
    public static void finishDkCalibration(Object manager) {
        if (!DkCalibrationUi.owns(manager)) return;
        boolean keep=DkCalibrationUi.finish();
        Peripheral p=peripheral;
        if (p!=null) p.finishCalibration(keep);
    }
    public static void completeDkCalibration(String method,Object[] arguments) {
        DkCalibrationUi.complete(method,arguments);
    }
    public static void prepareDkCalibration(String method,Object[] arguments) {
        DkCalibrationUi.prepare(method,arguments);
    }
    public static void prepareDkCalibrationCard(Object manager,boolean retry) {
        DkCalibrationUi.prepareCard(manager,retry);
    }
    public static void showDkCalibrationDialog(Object manager,Dialog dialog) {
        DkCalibrationUi.show(manager,dialog);
    }
    public static boolean dkCalibrationTarget(boolean supported) {
        // Quest has no PICO store launcher. Offer the original V1 calibration
        // button when the selected pair is connected, including an icon launch.
        Peripheral p=dk();
        return supported || (p!=null && p.streamIds().length==2);
    }
    public static void dkEntryResumed(Object fragment) { DkEntry.resumed(fragment); }
    public static void startDkCalibration(Object manager,int card) {
        DkEntry.cancel();
        DkCalibrationUi.start(manager,card);
    }
    public static void dismissDkCalibrationDialog(Object manager) {
        DkCalibrationUi.dismiss(manager);
    }
    public static String noHardwareSerial() { return android.os.Build.UNKNOWN; }
    // The original launcher remains responsible for the OS dialog. Only limit
    // automatic retries on the same home window. A new window can request again.
    private static final java.util.WeakHashMap<Activity,Boolean> storageRequested=new java.util.WeakHashMap<>();
    private static final String REQUESTED="dev.qph.swift.storageRequestIssued";
    public static synchronized boolean offerStorageRequest(Activity activity) {
        return activity!=null && !activity.isFinishing() && !activity.isDestroyed()
                && storageRequested.put(activity,Boolean.TRUE)==null;
    }
    public static int uiCalibration(int status) {
        return status==1 || status==2 ? status : 0;
    }
    public static int powerMode() { return SwiftPower.mode(app); }
    public static void observePower(android.database.ContentObserver observer) {
        SwiftPower.observe(app, observer);
    }
    public static void releasePower(android.database.ContentObserver observer) {
        SwiftPower.release(observer);
    }
    private static final class MainHandler {
        static final Handler INSTANCE=new Handler(Looper.getMainLooper());
    }
    public static Handler handler() { return MainHandler.INSTANCE; }
    public static boolean hasHeightUi() { return app!=null; }
    public static int fitnessHeight() { return SwiftFitProvider.read(app); }
    public static String heightChoice() {
        // Match the stock reel's initial position without persisting it.
        int cm=fitnessHeight();
        return Integer.toString(cm==0 ? 175 : cm);
    }
    public static int confirmHeight(String value) { return SwiftFitProvider.confirm(app,value); }
    public static void showSwiftPrompt(String message,int iconId,android.graphics.Bitmap icon) {
        SwiftPrompts.show(app,message,iconId,icon);
    }
    public static String getConfig(String key) {
        Application context=app;
        if (context!=null) try {
            return new SwiftSettings(context.getNoBackupFilesDir()).read(key);
        } catch (IOException|SecurityException|IllegalStateException error) {
            Log.w(TAG,"Unable to read app-local tracker option");
        }
        return SwiftSettings.fallback(key);
    }
    public static boolean setConfig(String key,String value) {
        Application context=app;
        if (context!=null) try {
            return new SwiftSettings(context.getNoBackupFilesDir()).write(key,value);
        } catch (IOException|SecurityException|IllegalStateException error) {
            Log.w(TAG,"Unable to store app-local tracker option");
        }
        return false;
    }
    public static boolean isAppVisible() {
        Application context=app;
        if (context==null || Build.VERSION.SDK_INT<33) return false;
        try {
            ActivityManager manager=context.getSystemService(ActivityManager.class);
            if (manager!=null) for (ActivityManager.AppTask task:manager.getAppTasks()) {
                ActivityManager.RecentTaskInfo info=task.getTaskInfo();
                if (info!=null && info.isVisible() && info.topActivity!=null &&
                        context.getPackageName().equals(info.topActivity.getPackageName())) return true;
            }
        } catch (SecurityException|IllegalArgumentException|IllegalStateException unavailable) {
            Log.w(TAG,"Tracker task status unavailable");
        }
        return false;
    }
    public static ComponentName startSwiftService(Context context,Intent intent) {
        return SwiftServiceCompat.start(context,intent,supports(2));
    }
    public static void bindLocal(ComponentName name) {
        // V1 uses the in-process Peripheral. Never start PICO's external KeepAliveService.
        if (name!=null && supports(2)) startSwiftService(app,new Intent().setComponent(name));
    }
    public static void unbindLocal(ComponentName name) {
        SwiftServiceCompat.release(app,name);
    }
    public static boolean bleAvailable() {
        return peripheral!=null && app.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }
    public static boolean supports(int version) { return version==1 && bleAvailable(); }
    public static int transport() { return supports(1) ? 1 : -1; }

    // PICO 4 Ultra (sparrow b8046), from /system/build.prop and /vendor/build.prop.
    // Only Swift's ROM accessors read these. Do not touch Build or Android properties.
    public static String puiVersion() { return "5.15.4"; }
    public static String internalVersion() {
        return "c000_rf01_bv1.0.1_sv5.15.4_202601232111_sparrow_b8046_user";
    }
    // The 5.15.4 APK includes both UIs. Firmware, pairing and background services
    // continue to use supports() / transport(), even while the V2 page is visible.
    public static boolean supportsUi(int version) { return version==2 || supports(version); }
    public static int homeVersion() {
        int selected=chosenHome;
        if (selected==0) selected="1".equals(getConfig(SwiftSettings.HOME)) ? 1 : 2;
        return selected==1 && supportsUi(1) ? 1 : 2;
    }
    public static int coverVersion() {
        // No active PICO transport. The original neutral branch takes both buttons
        // straight to their own pages without switching radios or removing bonds.
        return 0;
    }
    private static void selectHome(int version) {
        chosenHome=version;
        if (!setConfig(SwiftSettings.HOME,Integer.toString(version)))
            Log.w(TAG,"Tracker page selection is temporary");
        if (peripheral!=null) peripheral.homeChanged();
    }
    public static void chooseRetail() { selectHome(2); }
    public static void chooseDeveloper() { selectHome(1); }
    public static void switchUi(Activity activity,int position) {
        if (activity==null || activity.isFinishing() || activity.isDestroyed()
                || (position!=0 && position!=1)) return;
        int page=position+1, previous=homeVersion();
        if (page==previous || !supportsUi(page)) return;
        // Re-enter through the stock launcher, including its privacy and guide checks.
        selectHome(page);
        try {
            activity.startActivity(new Intent().setClassName(activity,"com.pvr.swift.MainActivity"));
            activity.finish();
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            selectHome(previous);
            Log.w(TAG,"Tracker page switch unavailable");
        }
    }
    public static boolean needsPicoRadioReload() { return false; }
    public static String unityLibraries(Context context) {
        return context.getApplicationInfo().sourceDir+"!/lib/arm64-v8a";
    }
    public static int profile(BluetoothAdapter bt,int profile) {
        if (bt!=null) try {return bt.getProfileConnectionState(profile);}
        catch (SecurityException ignored) {}
        return BluetoothProfile.STATE_DISCONNECTED;
    }
    public static boolean bluetoothEnabled(BluetoothAdapter bt) {
        try {return bt!=null && bt.isEnabled();}
        catch(SecurityException e) {return false;}
    }
    public static boolean requestBluetooth(BluetoothAdapter bt) {
        try {
            if (bt!=null && bt.isEnabled()) return true;
            app.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                app.startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                message("请在 Quest 设置中开启蓝牙");
            }
        }
        return false;
    }
    public static void targetCalibration(Intent intent) {
        String action=intent.getAction();
        if ("pvr.intent.action.swift.vst".equals(action) || "pvr.intent.action.swift.vst.tob".equals(action))
            intent.setClassName(app,"com.pvr.swift.receiver.SwiftReceiver");
    }
    public static void openCalibration(int enterMode) {
        CalibrationActivity.launch(app,new CalibrationRequest(enterMode));
    }
    public static void openCalibration(int failMode,int avatarMode) {
        CalibrationActivity.launch(app,new CalibrationRequest(failMode,avatarMode));
    }
    public static void calibrationShown() { CalibrationActivity.shown(); }
    public static void calibrationClosed() { CalibrationActivity.closed(); }
    public static void attachPanel(android.view.View view,int flags) { CalibrationActivity.panel(view,flags); }
    public static void detachPanel(android.view.View view) { CalibrationActivity.panel(view,0); }
    public static double xrPitch() { return CalibrationActivity.pitch(); }
    public static void previewResumed(android.view.View view) { PreviewSession.resume(view); }
    public static void previewPaused(android.view.View view) { PreviewSession.pause(view); }
    public static void resetPreviewTips(android.view.View player) { PreviewFloor.bind(player,null,0,null); }
    public static void previewTips(android.view.View player,android.widget.TextView tips,int warning,
                                   com.pvr.swift.profile.SwiftV2Event event) {
        PreviewFloor.bind(player,tips,warning,event);
    }
    public static float previewDifference(android.view.View player) {
        return PreviewSession.difference(player);
    }
    public static void adjustFloor(Context context) {
        // The Quest Settings search result points at the specific floor-level row.
        // Let the system own confirmation, tracking-space changes and cancellation.
        try {
            context.startActivity(new Intent("com.oculus.action.SETTINGS")
                    .setClassName("com.oculus.panelapp.settings","com.oculus.panelapp.settings.SettingsActivity")
                    .putExtra("uri","/boundary?setting=boundary_adjust_floor")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Log.i("QPH-Preview","floor_item_requested");
            return;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Log.w("QPH-Preview","floor_item_unavailable");
        }
        try {
            context.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)
                    .setPackage("com.oculus.vrshell").addCategory("com.oculus.intent.category.2D")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Log.i("QPH-Preview","floor_settings_requested");
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Log.w("QPH-Preview","floor_ui_unavailable");
            message("请在 Quest 设置中检查边界和地面高度");
        }
    }

    public static void send(Context context,Intent intent) {
        // Keep Swift broadcasts inside this copy when an unmodified package is also installed.
        targetCalibration(intent);
        if (intent.getComponent()==null && intent.getPackage()==null)
            intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }
    public static Intent register(Context ctx,BroadcastReceiver receiver,IntentFilter filter) {
        // V1 mixes protected adapter state events with app-private Swift events. Bluetooth
        // broadcasts can originate from a privileged UID distinct from the Android system UID.
        if (filter.hasAction(BluetoothAdapter.ACTION_STATE_CHANGED)) {
            IntentFilter local=new IntentFilter();
            for(int index=0;index<filter.countActions();index++) {
                String action=filter.getAction(index);
                if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) local.addAction(action);
            }
            Intent sticky=ctx.registerReceiver(receiver,new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                    Context.RECEIVER_EXPORTED);
            if (local.countActions()==0) return sticky;
            filter=local;
        }
        return ctx.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
    }
    static boolean allowed(String permission) {
        return app.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;
    }
    static void message(String message) {
        new Handler(Looper.getMainLooper()).post(()->Toast.makeText(app,message,Toast.LENGTH_LONG).show());
    }
    public void onActivityResumed(Activity activity) {
        if (!"com.pvr.swift.MainV1Activity".equals(activity.getClass().getName())) return;
        if (!asked) {
            asked=true;
            ArrayList<String> missing=new ArrayList<>();
            for(String p:new String[]{Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN})
                if (!allowed(p)) missing.add(p);
            // Swift targets SDK 29. Its BLE scans require the legacy fine location permission.
            if (!allowed(Manifest.permission.ACCESS_FINE_LOCATION)) {
                missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
                missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
            }
            if (!missing.isEmpty()) activity.requestPermissions(missing.toArray(new String[0]),0x5148);
        }
        peripheral.resume();
        if (!probed) {
            probed=true;
            new Thread(()->{
                try {
                    System.loadLibrary("qph_swift_probe");
                    String version=engineVersion();
                    if (version!=null) Log.i(TAG,"PICO pose engine version="+version+", no tracking session");
                } catch (LinkageError|RuntimeException e) { Log.e(TAG,"Pose engine unavailable",e); }
            },"PicoPoseVersion").start();
        }
    }
    public void onActivityStarted(Activity a) {}
    public void onActivityStopped(Activity a) {
        if ("com.pvr.swift.MainV1Activity".equals(a.getClass().getName())) peripheral.stopped();
    }
    public void onActivityPaused(Activity a) {}
    public void onActivityCreated(Activity a,Bundle b) {
        if (b!=null && b.getBoolean(REQUESTED,false)) {
            synchronized (Platform.class) { storageRequested.put(a,Boolean.TRUE); }
        }
    }
    public void onActivityDestroyed(Activity a) {
        if ("com.pvr.swift.MainV1Activity".equals(a.getClass().getName())) {
            DkCalibrationUi.hostDestroyed(a);
            asked=false;
            peripheral.destroy();
        }
    }
    public void onActivitySaveInstanceState(Activity a,Bundle b) {
        // Keep only the fact that this window already launched the dialog.
        // The stock Android permission check is still performed on every resume.
        synchronized (Platform.class) {
            if (storageRequested.containsKey(a)) b.putBoolean(REQUESTED,true);
        }
    }
}
