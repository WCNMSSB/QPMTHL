package android.app;

import android.content.*;
import android.content.pm.PackageManager;

public class Activity extends Context {
    public Intent intent;
    public Intent getIntent() { return intent; }
    public boolean finishing, destroyed, accepted = true;
    public final PackageManager pm = new PackageManager();
    public ServiceConnection connection;
    public ComponentName component;
    public Application.ActivityLifecycleCallbacks callback;
    public int binds, releases;
    public PackageManager getPackageManager() { return pm; }
    public String getPackageName() { return "com.picovr.picostreamassistant"; }
    public boolean isFinishing() { return finishing; }
    public boolean isDestroyed() { return destroyed; }
    public void registerActivityLifecycleCallbacks(Application.ActivityLifecycleCallbacks c) { callback = c; }
    public void unregisterActivityLifecycleCallbacks(Application.ActivityLifecycleCallbacks c) {
        assert callback == c;
        callback = null;
    }
    public boolean bindService(Intent i, ServiceConnection c, int flags) {
        assert flags == 1 && connection == null;
        component = i.getComponent();
        assert "com.pvr.swift".equals(component.getPackageName());
        assert "dev.qph.swift.DkVrService".equals(component.getClassName());
        connection = c;
        ++binds;
        return accepted;
    }
    public void unbindService(ServiceConnection c) {
        assert c == connection;
        connection = null;
        ++releases;
    }
}
