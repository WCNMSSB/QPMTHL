package android.bluetooth;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** Scripted API 34 transport. DkGatt owns all connection state and command scheduling. */
public class BluetoothGatt {
    private final BluetoothGattCallback callback;
    private final BluetoothGattService service = new BluetoothGattService();
    private int mtu;
    private boolean discovered, subscribed, descriptorWritten;
    private byte[] request;
    public byte[] factory;
    public boolean sw097, refuseButton;
    public int corrupt, factoryStatus;
    public int nextCommand() { return request==null ? -1 : request[1]&255; }
    public int priority = -1, closed, writes, priorityRequests;

    public BluetoothGatt(BluetoothGattCallback callback) { this.callback = callback; }
    public void disconnect() {}
    public void close() { closed++; }
    public boolean requestMtu(int value) {
        mtu = value;
        return true;
    }
    public boolean discoverServices() {
        discovered = mtu > 0;
        return discovered;
    }
    public BluetoothGattService getService(UUID id) {
        return discovered && id.toString().equals("0000fff0-0000-1000-8000-00805f9b34fb") ? service : null;
    }
    public boolean setCharacteristicNotification(BluetoothGattCharacteristic ch, boolean enable) {
        subscribed = enable && ch == service.rx;
        return subscribed;
    }
    public int writeDescriptor(BluetoothGattDescriptor d, byte[] value) {
        descriptorWritten = d == service.rx.descriptor && subscribed && Arrays.equals(value, new byte[]{1, 0});
        return descriptorWritten ? 0 : 1;
    }
    public int writeCharacteristic(BluetoothGattCharacteristic ch, byte[] data, int flags) {
        assert descriptorWritten && closed == 0 && request == null && ch == service.tx && flags == 2;
        if (data[1]==0x12) {
            assert Arrays.equals(data,new byte[]{(byte)0xaa,0x12,0});
            if (refuseButton) return 1;
        }
        request = data.clone();
        writes++;
        return 0;
    }
    public boolean requestConnectionPriority(int value) {
        ++priorityRequests;
        priority = value;
        return true;
    }

    public void negotiate(int negotiatedMtu, int status) {
        callback.onConnectionStateChange(this, 0, 2);
        assert mtu == 512;
        callback.onMtuChanged(this, negotiatedMtu, status);
    }
    public void begin() {
        negotiate(517, 0);
        assert discovered;
        callback.onServicesDiscovered(this, 0);
        assert descriptorWritten && writes == 0;
        callback.onDescriptorWrite(this, service.rx.descriptor, 0);
    }
    public void setup() {
        begin();
        respond(5, 0);
        respond(1, 0);
        respond(10, 0);
    }
    public void drop(int status) { callback.onConnectionStateChange(this, status, 0); }
    public void receive(byte... data) { callback.onCharacteristicChanged(this, service.rx, data); }
    public void live() { receive(new byte[]{4, 3, 2, 1}); }
    public void updated(int interval,int latency,int status) {
        callback.onConnectionUpdated(this,interval,latency,600,status);
    }

    public void finishButton(int status) {
        assert nextCommand()==0x12;
        request=null;
        callback.onCharacteristicWrite(this,service.tx,status);
    }
    static void checksum(byte[] data) {
        int crc=0;
        for(int i=0;i<data.length-1;i++) {
            int octet=data[i]&255;
            for(int j=0;j<8;j++) {
                int carry=(crc^octet)&1;
                crc=(crc>>>1)^(carry*140);
                octet>>>=1;
            }
        }
        data[data.length-1]=(byte)crc;
    }
    public void respond(int opcode, int expected) {
        assert request != null && request[0] == (byte) 0xaa && request[1] == opcode && request[2] == expected
                : "unexpected write " + Arrays.toString(request);
        request = null;
        byte[] data = new byte[opcode == 5 ? (sw097?148:147) : opcode == 1 ? (sw097?64:63) : 4];
        data[0] = (byte) 0xbb;
        data[1] = (byte) opcode;
        data[2] = (byte) (opcode == 10 ? 64 : opcode == 3 ? 1 : expected);
        data[3] = 1;
        if (opcode==5 && factory!=null) {
            assert factory.length==144;
            System.arraycopy(factory,0,data,3,144);
        }
        if (opcode == 1) {
            byte[] name = "Pico Swift".getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(name, 0, data, 2, name.length);
        }
        if (sw097 && opcode==1) {
            System.arraycopy("C2210".getBytes(StandardCharsets.US_ASCII),0,data,21,5);
            System.arraycopy("SW097".getBytes(StandardCharsets.US_ASCII),0,data,43,5);
        }
        if (sw097 && opcode==5) data[2]=(byte)factoryStatus;
        if (sw097 && (opcode==5 || opcode==1 || opcode==0x12)) {
            checksum(data);
            if (opcode==corrupt) data[data.length-1]^=1;
        }
        // Alternate the order of ATT write completion and the remote notification.
        // No further request is allowed until both callbacks have arrived.
        if (writes % 2 == 0) {
            callback.onCharacteristicWrite(this, service.tx, 0);
            assert request == null;
            receive(data);
        } else {
            receive(data);
            assert request == null;
            callback.onCharacteristicWrite(this, service.tx, 0);
        }
    }
}
