package android.app;

import android.content.*;
import android.content.pm.PackageManager;
import java.io.File;

public class Application extends Context {
    public interface ActivityLifecycleCallbacks {}
    private final File dir;
    private final PackageManager pm=new PackageManager();
    public Application(File dir) { this.dir=dir; }
    public String getPackageName() { return getProcessName(); }
    public static String getProcessName() { return "com.pvr.swift"; }
    public PackageManager getPackageManager() { return pm; }
    public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks listener) {}
    public File getNoBackupFilesDir() { return dir; }
    public ComponentName startService(Intent intent) { throw new AssertionError("unexpected service"); }
    public boolean stopService(Intent intent) { throw new AssertionError("unexpected service"); }
}
