package android.bluetooth;

import android.content.Context;
import android.os.Handler;

public class BluetoothDevice implements android.os.Parcelable {
    public static final String EXTRA_DEVICE="android.bluetooth.device.extra.DEVICE";
    public static final String EXTRA_BOND_STATE="android.bluetooth.device.extra.BOND_STATE";
    public static final String ACTION_BOND_STATE_CHANGED="android.bluetooth.device.action.BOND_STATE_CHANGED";
    public void writeToParcel(android.os.Parcel p,int flags) {}
    public int describeContents() { return 0; }
    public static final int BOND_NONE = 10;
    public static final int BOND_BONDING = 11;
    public static final int BOND_BONDED = 12;
    private final String address;
    public int state = BOND_BONDED;
    public BluetoothGatt gatt;
    public Handler delivery;
    public boolean automatic;

    public BluetoothDevice(String address) { this.address = address; }
    public String getAddress() { return address; }
    public int getBondState() { return state; }
    public BluetoothGatt connectGatt(Context context, boolean automatic, BluetoothGattCallback callback,
            int transport, int phy, Handler handler) {
        assert transport == 2 && phy == 1 && handler != null;
        delivery = handler;
        this.automatic = automatic;
        gatt = new BluetoothGatt(callback);
        return gatt;
    }
}
