package android.content;

public abstract class Context {
    public final android.content.res.Resources resources=new android.content.res.Resources();
    public android.content.res.Resources getResources() { return resources; }
    public android.graphics.drawable.Drawable getDrawable(int id) {
        if (id<0) throw new IllegalArgumentException();
        return new android.graphics.drawable.Drawable(id);
    }
    public android.os.PowerManager power=new android.os.PowerManager();
    public boolean denyPower;
    public boolean rejectReceiver;
    public BroadcastReceiver registered;
    public int registrations;
    public <T> T getSystemService(Class<T> type) {
        if (denyPower) throw new SecurityException();
        assert type==android.os.PowerManager.class;
        return type.cast(power);
    }
    public Intent registerReceiver(BroadcastReceiver receiver,IntentFilter filter,int flags) {
        assert flags==4 && filter.action.equals(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        if (rejectReceiver) throw new SecurityException();
        assert registered==null;
        registered=receiver;
        registrations++;
        return null;
    }
    public void unregisterReceiver(BroadcastReceiver receiver) {
        assert registered==receiver;
        registered=null;
        if (rejectReceiver) throw new IllegalArgumentException();
    }
    public final ContentResolver resolver=new ContentResolver();
    public Intent broadcast;
    public int broadcasts;
    public boolean denyBroadcast;
    public void sendBroadcast(Intent intent) {
        if (denyBroadcast) throw new SecurityException();
        broadcasts++;
        broadcast=intent;
    }
    public ContentResolver getContentResolver() { return resolver; }
    public android.content.pm.PackageManager getPackageManager() { throw new AssertionError(); }
    public java.io.File getNoBackupFilesDir() { throw new AssertionError(); }
    public abstract String getPackageName();
    public void startActivity(Intent request) { throw new AssertionError("unexpected activity"); }
    public abstract ComponentName startService(Intent intent);
    public abstract boolean stopService(Intent intent);
}
