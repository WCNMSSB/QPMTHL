package android.os;
import java.util.ArrayList;
public class Handler {
    private static final class Item {
        final long at;
        final Runnable task;
        Item(long value,Runnable run) { at=value; task=run; }
    }
    private static final ArrayList<Item> tasks=new ArrayList<>();
    public boolean post(Runnable task) { return postDelayed(task,0); }
    public boolean postDelayed(Runnable task,long delay) {
        synchronized(tasks) { tasks.add(new Item(SystemClock.now+delay,task)); }
        return true;
    }
    public static void drain() {
        for (;;) {
            Runnable next=null;
            synchronized(tasks) {
                for (int index=0;index<tasks.size();index++) if (tasks.get(index).at<=SystemClock.now) {
                    next=tasks.remove(index).task;
                    break;
                }
            }
            if (next==null) return;
            next.run();
        }
    }
    public static void advance(long delay) { SystemClock.now+=delay; drain(); }
}
