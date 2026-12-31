package android.os;

import java.util.HashMap;
import java.util.Map;

/** Synchronous main thread with manually fired deadlines, so tests never sleep. */
public class Handler {
    private static final Map<Runnable, Long> timers = new HashMap<>();
    private static final Map<Runnable,Object> tokens = new HashMap<>();
    private final Looper looper;

    public void dispatchMessage(Message message) { message.callback.run(); }
    public Handler(Looper looper) { this.looper = looper; }
    public Looper getLooper() { return looper; }
    public boolean post(Runnable task) {
        task.run();
        return true;
    }
    public boolean postDelayed(Runnable task, long delayMs) {
        if (timers.put(task, delayMs) != null) throw new AssertionError("duplicate timer");
        return true;
    }
    public boolean postDelayed(Runnable task,Object token,long ms) {
        tokens.put(task,token);
        return postDelayed(task,ms);
    }
    public void removeCallbacks(Runnable task) { timers.remove(task);tokens.remove(task); }
    public void removeCallbacksAndMessages(Object token) {
        for (Runnable r:new java.util.ArrayList<>(tokens.keySet()))
            if (tokens.get(r)==token) removeCallbacks(r);
    }

    public static void expectIdle() {
        assert timers.isEmpty() && tokens.isEmpty() : "remaining deadlines " + timers.values();
    }
    public static void fireOnlyTimer(long expectedMs) {
        assert timers.size() == 1 : timers.size();
        Runnable task = timers.keySet().iterator().next();
        long delay = timers.remove(task);
        tokens.remove(task);
        assert delay == expectedMs : delay;
        task.run();
    }
    public static void fireTimer(long expectedMs) {
        for (Map.Entry<Runnable,Long> timer:timers.entrySet()) {
            if (timer.getValue()!=expectedMs) continue;
            Runnable task=timer.getKey();
            timers.remove(task);
            tokens.remove(task);
            task.run();
            return;
        }
        throw new AssertionError("missing timer "+expectedMs+" among "+timers.values());
    }
}
