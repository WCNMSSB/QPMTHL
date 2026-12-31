package dev.qph.swift;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Host-only, fixed synthetic stream. No input files, GATT or application state. */
public final class DkSensorVectors {
    private final int slot;
    private final DkClock clock = new DkClock();
    private final DkSensorInput writer = new DkSensorInput();
    private final DkImu imu;

    private DkSensorVectors(int slot) {
        this.slot = slot;
        imu = new DkImu(1 + slot);
    }

    private void start(ByteBuffer out) {
        ByteBuffer raw = ByteBuffer.allocate(144).order(ByteOrder.LITTLE_ENDIAN);
        for (int j = 0; j < 3; ++j)
            for (int i = 0; i < 3; ++i) raw.putFloat((j*12 + 4*i)*4, 1.0f);
        if (!DkSensorInput.writeFactory(out, DkFactory.decode(raw.array()))) throw new AssertionError();
    }

    private void sample(ByteBuffer out, int i) {
        // First stream crosses its 24-bit clock boundary. After reconnection
        // the new session restarts with a smaller device time and sequence.
        int offset = slot == 1 ? 300000 : i >= 500 ? 10000 : 16700000;
        int seq = slot == 1 ? i : i % 500;
        int tick = offset + seq*500;
        ByteBuffer b = ByteBuffer.allocate(27).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte)0xcc).putShort((short)tick).put((byte)(tick >>> 16));
        b.putShort((short)(slot*2-1)).putShort((short)2).putShort((short)-3);
        b.putShort((short)0).putShort((short)1).putShort((short)2048);
        b.putShort((short)0).putShort((short)32973).putShort((short)32768).putShort((short)33178);
        b.put((byte)seq).put((byte)((slot+1)<<3));
        int crc = 0;
        for (int j = 0; j < 26; ++j) {
            crc ^= b.get(j) & 255;
            for (int k = 0; k < 8; ++k) crc = (crc >>> 1) ^ ((crc & 1) == 0 ? 0 : 0x8c);
        }
        b.put((byte)crc);
        long arrival = 100002000000L + i*5000000L + slot*100000L;
        DkImu.Sample data = imu.accept(b.array(), arrival);
        if (data == null || !writer.write(out, clock.fit(data.sensorNs, arrival), data))
            throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        ByteBuffer out = ByteBuffer.allocate(3*288 + 2000*96).order(ByteOrder.LITTLE_ENDIAN);
        DkSensorVectors a = new DkSensorVectors(0), b = new DkSensorVectors(1);
        a.start(out);
        b.start(out);
        for (int i = 0; i < 1000; ++i) {
            if (i == 500) {
                a = new DkSensorVectors(0);
                a.start(out);
            }
            a.sample(out, i);
            b.sample(out, i);
        }
        if (out.hasRemaining()) throw new AssertionError();
        System.out.write(out.array());
    }
}
