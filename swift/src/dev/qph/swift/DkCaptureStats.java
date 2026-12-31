package dev.qph.swift;

/** Count valid callback arrivals in consecutive, half-open 3s windows.
 * The stock standing page defaults to 3000 ms. Its 1.0 aligner rejects
 * counts below 100 and returns status 1 at 100. More than 100 samples is
 * only a necessary condition, and a usable head association is separate.
 */
final class DkCaptureStats {
    private static final long PERIOD = 3000000000L;
    private final int mode;
    private long start;
    private int current, minimum = Integer.MAX_VALUE, maximum;
    private long completed, shortWindows;

    DkCaptureStats(int latency, long nowNs) {
        mode = latency;
        start = nowNs;
    }

    private void advance(long nowNs) {
        long n = (nowNs - start) / PERIOD;
        if (n <= 0) return;
        // Include completely silent windows after a long pause, in constant time.
        completed += n;
        shortWindows += n - (current > 100 ? 1 : 0);
        minimum = Math.min(minimum, n == 1 ? current : 0);
        maximum = Math.max(maximum, current);
        start += n * PERIOD;
        current = 0;
    }

    void sample(long arrivalNs) {
        if (arrivalNs < start) return;
        advance(arrivalNs);
        ++current;
    }

    String report(long nowNs) {
        advance(nowNs);
        if (completed == 0) return null;
        String result = "DK capture latency=" + mode + " windows=" + completed + " min3s=" + minimum
                + " max3s=" + maximum + " atMost100=" + shortWindows;
        completed = shortWindows = maximum = 0;
        minimum = Integer.MAX_VALUE;
        return result;
    }
}
