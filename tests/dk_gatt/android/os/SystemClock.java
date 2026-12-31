package android.os;

public final class SystemClock {
    private static long now;
    public static long uptimeMillis() { return now; }
    public static long elapsedRealtime() { return now; }
    public static long elapsedRealtimeNanos() { return now*1000000L; }
    public static void advance(long millis) {
        assert millis >= 0;
        now += millis;
    }
}
