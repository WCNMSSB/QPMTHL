package android.bluetooth;

import java.util.UUID;

public class BluetoothGattCharacteristic {
    private final int flags;
    public final BluetoothGattDescriptor descriptor = new BluetoothGattDescriptor();

    public BluetoothGattCharacteristic(int flags) { this.flags = flags; }
    public int getProperties() { return flags; }
    public BluetoothGattDescriptor getDescriptor(UUID id) {
        return id.toString().equals("00002902-0000-1000-8000-00805f9b34fb") ? descriptor : null;
    }
}
