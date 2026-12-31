package dev.qph.swift;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Neo3 b5902 DK input layout. One writer per link and acknowledged mode.
 * A fitted callback time has the correct units, but is not an OpenXR time.
 * Reject unusable times instead of interpolating or replaying older input.
 */
final class DkSensorInput {
    static final int FRAME_BYTES = 96;
    static final int PARAM_BYTES = 36 * 8;
    private long lastHost = -1, lastSensor = -1;

    /** Writes one complete record or leaves the destination and history unchanged. */
    boolean write(ByteBuffer dest, long hostNs, DkImu.Sample sample) {
        if (!room(dest, FRAME_BYTES) || sample == null || hostNs <= 0 || hostNs <= lastHost ||
                sample.sensorNs < 0 || sample.sensorNs <= lastSensor ||
                sample.measurements.length != 10) return false;
        for (double d : sample.measurements) if (!Double.isFinite(d)) return false;
        dest.putLong(hostNs).putLong(sample.sensorNs);
        for (double d : sample.measurements) dest.putDouble(d);
        lastHost = hostNs;
        lastSensor = sample.sensorNs;
        return true;
    }

    /** Numeric validation only. Parameters must come from this link's own factory reply. */
    static boolean writeFactory(ByteBuffer dest, double[] parameters) {
        if (!room(dest, PARAM_BYTES) || !DkFactory.valid(parameters)) return false;
        for (double d : parameters) dest.putLong(Double.doubleToRawLongBits(d));
        return true;
    }

    private static boolean room(ByteBuffer dest, int size) {
        return dest != null && !dest.isReadOnly() && dest.order() == ByteOrder.LITTLE_ENDIAN
                && dest.remaining() >= size;
    }
}
