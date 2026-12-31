package android.bluetooth;

public abstract class BluetoothGattCallback {
    public void onConnectionUpdated(BluetoothGatt g,int interval,int latency,int timeout,int status) {}
    public abstract void onConnectionStateChange(BluetoothGatt g, int status, int state);
    public abstract void onMtuChanged(BluetoothGatt g, int mtu, int status);
    public abstract void onServicesDiscovered(BluetoothGatt g, int status);
    public abstract void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status);
    public abstract void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status);
    public abstract void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] data);
    public abstract void onServiceChanged(BluetoothGatt g);
}
