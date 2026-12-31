package android.os;

public class SystemClock {
    public static long time=10000;
    public static long uptimeMillis() { return ++time; }
    public static long elapsedRealtime() { return time; }
    public static long elapsedRealtimeNanos() { return time*1000000L; }
}
