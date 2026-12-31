package android.app;

import android.content.pm.PackageManager;

public class Service extends android.content.Context {
    public final PackageManager pm = new PackageManager();
    public String getPackageName() { return "com.pvr.swift"; }
    public PackageManager getPackageManager() { return pm; }
    public void onDestroy() {}
}
