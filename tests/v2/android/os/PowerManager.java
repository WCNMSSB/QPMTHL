package android.os;

public class PowerManager {
    public static final String ACTION_POWER_SAVE_MODE_CHANGED="android.os.action.POWER_SAVE_MODE_CHANGED";
    public boolean saving,denied;
    public boolean isPowerSaveMode() {
        if (denied) throw new IllegalStateException();
        return saving;
    }
}
