package android.app;
import android.content.pm.PackageManager;
public class Application extends android.content.Context {
    public interface ActivityLifecycleCallbacks {
        void onActivityStarted(Activity activity);
        void onActivityResumed(Activity activity);
        void onActivityPaused(Activity activity);
        void onActivityStopped(Activity activity);
        void onActivityDestroyed(Activity activity);
        void onActivityCreated(Activity activity,android.os.Bundle state);
        void onActivitySaveInstanceState(Activity activity,android.os.Bundle state);
    }
    public java.io.File storage;
    public final PackageManager pm=new PackageManager();
    public PackageManager getPackageManager() { return pm; }
    public int checkSelfPermission(String permission) { return 0; }
    public java.io.File getNoBackupFilesDir() { return storage; }
}
