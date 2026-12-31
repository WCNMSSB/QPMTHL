package android.os;
public final class SystemClock {
    public static long offset;
    public static long uptimeMillis() { return elapsedRealtime(); }
    public static long elapsedRealtime() { return elapsedRealtimeNanos()/1000000L; }
    public static long elapsedRealtimeNanos() { return System.nanoTime()+offset; }
}
