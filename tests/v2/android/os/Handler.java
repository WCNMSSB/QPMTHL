package android.os;

public class Handler {
    private static Runnable pending;
    public Handler(Looper main) { assert main==Looper.getMainLooper(); }
    public boolean post(Runnable task) {
        assert pending==null;
        pending=task;
        return true;
    }
    public static boolean idle() { return pending==null; }
    public boolean postDelayed(Runnable task,long delay) {
        assert delay==250;
        return post(task);
    }
    public void removeCallbacks(Runnable task) {
        if (pending==task) pending=null;
    }
    public static void dispatch() {
        Runnable task=pending;
        pending=null;
        task.run();
    }
}
