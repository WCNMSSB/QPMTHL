package android.bluetooth;
import java.util.*;
public class BluetoothAdapter {
    public static final String ACTION_STATE_CHANGED="android.bluetooth.adapter.action.STATE_CHANGED";
    public final Set<BluetoothDevice> bonds=new LinkedHashSet<>();
    public boolean enabled=true;
    public boolean isEnabled() { return enabled; }
    public Set<BluetoothDevice> getBondedDevices() { return new LinkedHashSet<>(bonds); }
    public static boolean checkBluetoothAddress(String key) { return key.matches("[0-9A-F]{2}(:[0-9A-F]{2}){5}"); }
}
