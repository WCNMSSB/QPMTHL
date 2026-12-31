package android.app;

import android.content.*;

public class Activity extends Context {
    public boolean finishing,destroyed,refused;
    public boolean permission;
    public int checkSelfPermission(String name) {
        assert name.equals("android.permission.WRITE_EXTERNAL_STORAGE");
        return permission?0:-1;
    }
    public Intent launched;
    public String getPackageName() { return Application.getProcessName(); }
    public boolean isFinishing() { return finishing; }
    public boolean isDestroyed() { return destroyed; }
    public void finish() { finishing=true; }
    public void startActivity(Intent request) {
        if (refused) throw new SecurityException("denied");
        assert launched==null;
        launched=request;
    }
    public ComponentName startService(Intent intent) { throw new AssertionError("unexpected service"); }
    public boolean stopService(Intent intent) { throw new AssertionError("unexpected service"); }
}
