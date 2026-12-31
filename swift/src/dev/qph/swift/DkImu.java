package dev.qph.swift;

/**
 * One DK GATT connection, one clock. Units/offsets verified against Neo3
 * SwiftTracker::parseImuData, not the Station event used by retail trackers.
 * Nothing here assigns a foot, applies factory calibration or infers a pose.
 */
final class DkImu {
    static final int MAX_ID = 31;
    private static final int MASK = 0xffffff;
    private static final long TICK_NS = 10000L;
    private static final double GYRO = 0.001065264417860243;
    private static final double ACCEL = 0.0047900390625;
    private final int expected;
    private int previous = -1, index;
    private long sensorTicks, arrival;
    private int valid, malformed, checksum, foreign, duplicate, old, gaps;

    DkImu(int id) { expected = id; }

    static final class Sample {
        final long sensorNs, arrivalNs;
        final int sequence;
        // Temperature, three gyro, three acceleration, three magnetic field values.
        final double[] measurements;
        private Sample(long ticks, long when, byte[] frame) {
            sensorNs = ticks * TICK_NS;
            arrivalNs = when;
            sequence = frame[24] & 255;
            measurements = new double[] {
                (short)u16(frame,16)/132.48 + 25.0,
                (short)u16(frame,4)*GYRO, (short)u16(frame,6)*GYRO, (short)u16(frame,8)*GYRO,
                (short)u16(frame,10)*ACCEL, (short)u16(frame,12)*ACCEL, (short)u16(frame,14)*ACCEL,
                (u16(frame,18)-32768)/10.24, (u16(frame,20)-32768)/10.24, (u16(frame,22)-32768)/10.24
            };
        }
    }

    private static int u16(byte[] bytes, int pos) {
        return (bytes[pos] & 255) | ((bytes[pos+1] & 255) << 8);
    }

    // CRC-8/MAXIM-DOW, initial zero. The last byte is not part of the input.
    static boolean checksumOK(byte[] bytes) {
        if (bytes==null || bytes.length<2) return false;
        int crc=0;
        for (int i=0;i<bytes.length-1;i++) {
            crc ^= bytes[i] & 255;
            for (int bit=0;bit<8;bit++) crc=(crc>>>1)^((crc&1)==0 ? 0 : 0x8c);
        }
        return crc==(bytes[bytes.length-1]&255);
    }

    Sample accept(byte[] frame, long nowNs) {
        if (frame==null || frame.length!=27 || (frame[0]&255)!=0xcc) {
            ++malformed;
            return null;
        }
        if (!checksumOK(frame)) { ++checksum;return null; }
        if (expected<1 || expected>MAX_ID || ((frame[25]&255)>>>3)!=expected) {
            ++foreign;
            return null;
        }
        int ticks=u16(frame,1) | (frame[3]&255)<<16;
        int seq=frame[24]&255;
        if (previous<0) {
            sensorTicks=ticks;
        } else {
            int delta=(ticks-previous)&MASK;
            if (delta==0) { ++duplicate;return null; }
            // Ordered ATT notifications. Reject a late frame rather than treating a
            // backward step as nearly 168 seconds. A new connection has a new clock.
            if (nowNs<arrival || delta>MASK/2) { ++old;return null; }
            if (((seq-index)&255)!=1) ++gaps;
            sensorTicks+=delta;
        }
        previous=ticks;
        index=seq;
        arrival=nowNs;
        ++valid;
        return new Sample(sensorTicks,nowNs,frame);
    }

    // Disable/enable can span multiple device-clock wraps.
    void resetClock() { previous=-1; }
    String report() {
        String counts="DK sensor accepted="+valid+" format="+malformed+" crc="+checksum+
                " idMismatch="+foreign+" duplicate="+duplicate+" late="+old+" gaps="+gaps;
        valid=malformed=checksum=foreign=duplicate=old=gaps=0;
        return counts;
    }
}
