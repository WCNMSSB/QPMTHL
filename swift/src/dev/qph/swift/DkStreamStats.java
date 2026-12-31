package dev.qph.swift;

/** Arrival times at the Android callback, never tracker sample timestamps or raw data. */
final class DkStreamStats {
    private long start, last, maxGap;
    private int count, minLength, maxLength;

    DkStreamStats(long nowMs) {
        start = last = nowMs;
    }

    void received(long nowMs, int length) {
        maxGap = Math.max(maxGap, nowMs - last);
        last = nowMs;
        if (count == 0 || length < minLength) minLength = length;
        maxLength = Math.max(maxLength, length);
        count++;
    }

    // Include silence at either edge. Retain the last arrival across reporting windows.
    String report(long nowMs) {
        long elapsed = nowMs - start;
        long gap = Math.max(maxGap, nowMs - last);
        String hz = "n/a";
        if (elapsed > 0) {
            long tenths = (count * 10000L + elapsed / 2) / elapsed;
            hz = tenths / 10 + "." + tenths % 10;
        }
        String result = "windowMs=" + elapsed + " packets=" + count + " arrivalHz=" + hz
                + " maxGapMs=" + gap + " length=" + (count == 0 ? "n/a" : minLength + "-" + maxLength);
        start = nowMs;
        count = minLength = maxLength = 0;
        maxGap = 0;
        return result;
    }
}
