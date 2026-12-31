package android.bluetooth;

import java.util.UUID;

public class BluetoothGattService {
    public final BluetoothGattCharacteristic tx = new BluetoothGattCharacteristic(8);
    public final BluetoothGattCharacteristic rx = new BluetoothGattCharacteristic(16);

    public BluetoothGattCharacteristic getCharacteristic(UUID id) {
        switch (id.toString()) {
            case "0783b03e-8535-b5a0-7140-a304d2495cba": return tx;
            case "0783b03e-8535-b5a0-7140-a304d2495cb8": return rx;
            default: return null;
        }
    }
}
