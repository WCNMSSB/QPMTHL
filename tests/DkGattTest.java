package dev.qph.swift;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import android.bluetooth.BluetoothDevice;

public final class DkGattTest {
    private static final String ADDRESS = "01:02:03:04:05:06";
    private static final byte[] MFG = {0x30, 0x20, 0x10};

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < result.length; ++i) result[i] = (byte) values[i];
        return result;
    }

    private static byte[] payload(int command, int size) {
        byte[] result = new byte[size];
        result[0] = (byte) 0xbb;
        result[1] = (byte) command;
        return result;
    }

    private static void put(byte[] data, int offset, String value) {
        byte[] raw = value.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(raw, 0, data, offset, raw.length);
    }

    private static void rejects(Runnable invalid) {
        try { invalid.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("unexpectedly accepted malformed input");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    private static void replay(int id, boolean master, boolean responseFirst) {
        DkGatt.Protocol link = new DkGatt.Protocol(ADDRESS, id, master);
        byte[][] tx = {
                bytes(0xaa, 5, 0), bytes(0xaa, 1, 0), bytes(0xaa, 10, 0),
                bytes(0xaa, 3, master ? 1 : 0, 0x81, 2, 0xa3, 4, 0x5b, 0xc6, id),
                bytes(0xaa, 11, 7, 0), bytes(0xaa, 2, 1, 0)
        };
        byte[] cal = payload(5, 147);
        for (int i = 3; i < cal.length; ++i) cal[i] = (byte) i;
        byte[] identity = payload(1, 63);
        put(identity, 2, "Pico Swift DK");
        put(identity, 21, "MODEL");
        put(identity, 26, "SN123456789012345");
        put(identity, 43, "1.2.3");
        put(identity, 54, "H2");
        byte[][] rx = {
                cal, identity, bytes(0xbb, 10, 92, 0),
                bytes(0xbb, 3, 1), bytes(0xbb, 11, 7), bytes(0xbb, 2, 1, 1)
        };
        for (int i = 0; i < tx.length; i++) {
            check(!link.ready());
            if (i == 3) check(link.configure(master, true));
            check(Arrays.equals(tx[i], link.request()));
            check(!link.reply(null) && !link.reply(bytes(0xbb)) && !link.reply(bytes(0, tx[i][1])));
            check(!link.reply(rx[(i + 1) % rx.length]));
            final byte[] truncated = Arrays.copyOf(rx[i], rx[i].length - 1);
            rejects(() -> link.reply(truncated));
            if (i == 3) rejects(() -> link.reply(bytes(0xbb, 3, 0)));
            if (i == 4) rejects(() -> link.reply(bytes(0xbb, 11, 99)));
            if (i == 5) {
                rejects(() -> link.reply(bytes(0xbb, 2, 1, 0)));
                rejects(() -> link.reply(bytes(0xbb, 2, 0, 1)));
            }
            if (responseFirst) {
                check(!link.reply(rx[i]));
                check(!link.reply(rx[i]));
                check(link.writeComplete());
            } else {
                check(!link.writeComplete());
                check(!link.writeComplete());
                check(link.reply(rx[i]));
            }
        }
        check(link.ready() && link.request() == null && !link.writeComplete());
        check(!link.reply(rx[rx.length - 1]));
        check("Pico Swift DK".equals(link.name));
        check("MODEL".equals(link.model) && "H2".equals(link.hardware));
        check("SN123456789012345".equals(link.serial));
        check("1.2.3".equals(link.firmware));
        check(link.battery == 92 && !link.readBattery(bytes(0xbb, 10, 101, 0)));
        check(link.readBattery(bytes(0xbb, 10, 0, 0)) && link.battery == 0);
        check(Arrays.equals(link.calibration, Arrays.copyOfRange(cal, 3, 147)));
        cal[3] = 0;
        check(link.calibration[0] == 3);
        check(link.streaming() && !link.configure(master, true));
        check(link.configure(master, false));
        check(!link.streaming());
        exchange(link, bytes(0xaa, 11, 99, 0), bytes(0xbb, 11, 99));
        rejects(() -> link.reply(bytes(0xbb, 2, 1, 1)));
        rejects(() -> link.reply(bytes(0xbb, 2, 0, 0)));
        exchange(link, bytes(0xaa, 2, 0, 0), bytes(0xbb, 2, 0, 1));
        check(link.ready() && !link.streaming() && !link.configure(master, false));
        check(link.configure(true, true));
        if (!master) exchange(link, bytes(0xaa, 3, 1, 0x81, 2, 0xa3, 4, 0x5b, 0xc6, id),
                    bytes(0xbb, 3, 1));
        exchange(link, bytes(0xaa, 11, 7, 0), bytes(0xbb, 11, 7));
        exchange(link, bytes(0xaa, 2, 1, 0), bytes(0xbb, 2, 1, 1));
        check(link.ready() && link.streaming());
    }

    private static void exchange(DkGatt.Protocol link, byte[] request, byte[] reply) {
        check(Arrays.equals(link.request(), request));
        check(!link.writeComplete());
        check(link.reply(reply));
    }

    private static void roles() {
        DkGatt.Roles<Object> roles = new DkGatt.Roles<>();
        Object first = new Object(), second = new Object();
        check(roles.master() == null && roles.remove(first) == null);
        roles.join(second); // second completed the initial reads before the first
        roles.join(first);
        check(roles.master() == second);
        check(roles.remove(first) == null && roles.master() == second);
        roles.join(first);
        check(roles.remove(second) == first && roles.master() == first);
        roles.join(second);
        check(roles.master() == first);
        roles.clear();
        check(roles.remove(first) == null && roles.master() == null);
    }

    private static void recovery() {
        DkRecovery retry = new DkRecovery();
        check(!retry.wanted() && retry.afterLoss() < 0);
        retry.start();
        check(!retry.automatic() && retry.connectionTimeoutMs()==20000);
        boolean automatic = false;
        for (int delay : new int[]{1500, 3000, 6000, 12000, 24000, 30000}) {
            automatic = !automatic;
            check(retry.wanted() && retry.afterLoss() == delay && retry.automatic() == automatic);
            check(retry.connectionTimeoutMs()==(automatic?(delay<24000?12000:180000):20000));
        }
        for (int i=0;i<10000;i++)
            check(retry.afterLoss() == 30000 && retry.automatic() == (i%2==0));
        retry.start();
        check(!retry.automatic() && retry.afterLoss() == 1500 && retry.automatic());
        retry.stop();
        check(!retry.wanted() && retry.afterLoss() < 0 && !retry.automatic());
        DkRecovery.Bond job = new DkRecovery.Bond(1000);
        check(!job.finished(BluetoothDevice.BOND_NONE, 1500));
        check(!job.finished(BluetoothDevice.BOND_BONDING, 2000));
        check(job.finished(BluetoothDevice.BOND_BONDED, 3000));
        job = new DkRecovery.Bond(3000);
        check(!job.finished(BluetoothDevice.BOND_BONDING, 3010));
        check(job.finished(BluetoothDevice.BOND_NONE, 3500));
        job = new DkRecovery.Bond(3500);
        check(job.finished(BluetoothDevice.BOND_NONE, 8500));
        job = new DkRecovery.Bond(4000);
        check(!job.finished(BluetoothDevice.BOND_BONDING, 48999));
        check(job.finished(BluetoothDevice.BOND_BONDING, 49000));
    }

    public static void main(String[] args) {
        check(DkGatt.matches("Pico Swift", MFG) && DkGatt.matches("Pico Swift 123", MFG));
        check(!DkGatt.matches("pico swift", MFG) && !DkGatt.matches(null, MFG));
        check(!DkGatt.matches("Pico Swift", null));
        check(!DkGatt.matches("Pico Swift", bytes(0x30, 0x20, 0x10, 0)));
        rejects(() -> new DkGatt.Protocol(ADDRESS, 0, false));
        rejects(() -> new DkGatt.Protocol(ADDRESS, 32, false));
        rejects(() -> new DkGatt.Protocol(ADDRESS, 256, false));
        rejects(() -> new DkGatt.Protocol("1:2:3", 1, true));
        replay(1, true, false);
        replay(2, false, true);
        replay(31, false, false);
        roles();
        recovery();
        System.out.println("PASS DK synthetic setup, role promotion, mode switching, bond and retry cases");
    }
}
