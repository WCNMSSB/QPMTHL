package android.os;
import java.util.*;

// Real deadlines. Drain main-looper tasks between radio notifications.
public class Handler {
    private static class Job {
        long time;
        Runnable run;
        Object token;
        Handler handler;
    }
    private static final List<Job> jobs=new ArrayList<>();
    private final Looper looper;
    public Handler() { this(Looper.getMainLooper()); }
    public Handler(Looper l) { looper=l; }
    public Looper getLooper() { return looper; }
    public boolean post(Runnable task) { return postDelayed(task,0); }
    public boolean postDelayed(Runnable task,long delay) { return postDelayed(task,null,delay); }
    public boolean postDelayed(Runnable task,Object token,long delay) {
        Job j=new Job();
        j.time=System.nanoTime()+1000000L*delay;
        j.run=task; j.token=token; j.handler=this;
        synchronized(jobs) { jobs.add(j); }
        return true;
    }
    public void handleMessage(Message m) {}
    public void removeCallbacks(Runnable task) {
        synchronized(jobs) { jobs.removeIf(j->j.handler==this && j.run==task); }
    }
    public void removeCallbacksAndMessages(Object token) {
        synchronized(jobs) { jobs.removeIf(j->j.handler==this && (token==null || j.token==token)); }
    }
    public static void drain() {
        for (int i=0;i<10000;i++) {
            Job first=null;
            synchronized(jobs) {
                for (Job j:jobs) if (first==null || j.time<first.time) first=j;
                if (first==null || first.time>System.nanoTime()) return;
                jobs.remove(first);
            }
            first.run.run();
        }
        throw new AssertionError("main loop never idle");
    }
}
