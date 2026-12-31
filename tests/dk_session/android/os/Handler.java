package android.os;
public class Handler {
    public static final java.util.HashMap<Runnable,Long> timers = new java.util.HashMap<>();
    public Handler(Looper main) {}
    public boolean post(Runnable task) { task.run(); return true; }
    public void handleMessage(Message message) {}
    public void removeCallbacks(Runnable task) { timers.remove(task); }
    public boolean postDelayed(Runnable task,long delay) {
        if (timers.put(task,delay) != null) throw new AssertionError("duplicate deadline");
        return true;
    }
    public static void heartbeat() {
        assert timers.size() == 1;
        Runnable task = timers.keySet().iterator().next();
        assert timers.remove(task) == 1000;
        task.run();
    }
    public static void expireHead() {
        for (Runnable task:new java.util.ArrayList<>(timers.keySet())) if (timers.get(task)==100) {
            timers.remove(task);
            task.run();
            return;
        }
        throw new AssertionError("missing head timeout");
    }
}
