package android.os;
public final class Handler {
    public static final java.util.ArrayDeque<Runnable> pending=new java.util.ArrayDeque<>();
    public boolean post(Runnable task) { pending.add(task); return true; }
    public static final java.util.ArrayDeque<Runnable> delayed=new java.util.ArrayDeque<>();
    public boolean postDelayed(Runnable task,long delay) {
        delayed.add(()->{ SystemClock.advance(delay); task.run(); });
        return true;
    }
    public static void drain() { while (!pending.isEmpty()) pending.remove().run(); }
}
