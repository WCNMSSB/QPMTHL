package android.content;

import android.app.NotificationManager;
import android.bluetooth.BluetoothManager;
import android.content.pm.ApplicationInfo;
import java.util.HashMap;
import java.lang.reflect.Proxy;

/** One test application sandbox. No stub contacts a real Android service. */
public class Context {
    public java.io.File getNoBackupFilesDir() { throw new AssertionError(); }
    public final BluetoothManager bluetooth=new BluetoothManager();
    public final HashMap<String,Object> prefs=new HashMap<>();
    public boolean deny;
    public int starts,stops,broadcasts;
    public final java.util.List<Intent> launches=new java.util.ArrayList<>();
    public void startActivity(Intent intent) { launches.add(intent); }
    public void startActivity(Intent intent,android.os.Bundle options) { launches.add(intent); }
    public final java.util.List<Intent> sentBroadcasts=new java.util.ArrayList<>();
    public BroadcastReceiver listener;
    public String getPackageName() { return "com.pvr.swift"; }
    public Context getApplicationContext() { return this; }
    public ApplicationInfo getApplicationInfo() { return new ApplicationInfo(); }
    public <T> T getSystemService(Class<T> type) {
        if (type==BluetoothManager.class) return type.cast(bluetooth);
        if (type==NotificationManager.class) return type.cast(new NotificationManager());
        throw new AssertionError(type);
    }
    public SharedPreferences getSharedPreferences(String name,int mode) {
        assert name.equals("qph_swift_ble") && mode==0;
        return (SharedPreferences)Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class, SharedPreferences.Editor.class}, (proxy,m,a)->{
            switch(m.getName()) {
            case "contains":return prefs.containsKey(a[0]);
            case "getAll":return new HashMap<>(prefs);
            case "getBoolean":case "getInt":case "getString":return prefs.getOrDefault(a[0],a[1]);
            case "putBoolean":case "putInt":case "putString":prefs.put((String)a[0],a[1]);return proxy;
            case "remove":prefs.remove(a[0]);return proxy;
            case "apply":return null;
            case "edit":return proxy;
            default:throw new AssertionError(m);
            }
        });
    }
    public Intent registerReceiver(BroadcastReceiver listener,IntentFilter filter,int flags) {
        this.listener=listener;
        return null;
    }
    public void sendBroadcast(Intent intent) {
        assert getPackageName().equals(intent.getPackage());
        ++broadcasts;
        sentBroadcasts.add(intent);
    }
    public ComponentName startForegroundService(Intent intent) {
        if (deny) throw new IllegalStateException();
        ++starts;
        assert intent.target.getClassName().equals("dev.qph.swift.DkReconnectService");
        return intent.target;
    }
    public boolean stopService(Intent intent) {
        ++stops;
        return true;
    }
}
