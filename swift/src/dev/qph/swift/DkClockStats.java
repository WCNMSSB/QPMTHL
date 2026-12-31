package dev.qph.swift;

/** Estimate sample time from local callbacks. Do not assume synchronization
 * with a headset or publish a sample for use as a pose. Statistics roll over
 * after each report. The fit survives reports but not a new mode or link.
 */
final class DkClockStats {
    private final int mode;
    private final DkClock clock = new DkClock();
    private int fits, invalid, stalled, ahead, measured, delayed;
    private long maxLagUs, maxQueueMs, previous;

    DkClockStats(int value) { mode = value; }

    long observe(DkImu.Sample sample, long queueMs) {
        long fitted = clock.fit(sample.sensorNs, sample.arrivalNs);
        if (fitted < 0) {
            ++invalid;
            return -1;
        }
        ++fits;
        if (previous > 0 && fitted <= previous) ++stalled;
        previous = fitted;
        long lagNs = sample.arrivalNs - fitted;
        if (lagNs < 0) ++ahead;
        else maxLagUs = Math.max(maxLagUs, (lagNs + 500) / 1000);
        if (queueMs >= 0) {
            ++measured;
            if (queueMs >= 10) ++delayed;
            maxQueueMs = Math.max(maxQueueMs, queueMs);
        }
        return fitted;
    }

    String report() {
        String result = "DK fit latency=" + mode + " fits=" + fits + " invalid=" + invalid
                + " stalled=" + stalled + " ahead=" + ahead + " maxLagUs=" + maxLagUs
                + " measured=" + measured + " delayed=" + delayed + " maxQueueMs=" + maxQueueMs;
        fits = invalid = stalled = ahead = measured = delayed = 0;
        maxLagUs = maxQueueMs = 0;
        return result;
    }
}
