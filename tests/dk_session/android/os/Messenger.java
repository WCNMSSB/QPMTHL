package android.os;
import java.util.ArrayDeque;

public class Messenger {
    private static class Endpoint implements IBinder {
        final Handler handler;
        Endpoint(Handler h) { handler = h; }
    }
    private final Endpoint ep;
    public static int sender;
    public static final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    public Messenger(Handler h) { ep = new Endpoint(h); }
    public Messenger(IBinder b) { ep = (Endpoint)b; }
    public IBinder getBinder() { return ep; }
    @Override public boolean equals(Object other) { return other instanceof Messenger && ((Messenger)other).ep==ep; }
    @Override public int hashCode() { return System.identityHashCode(ep); }
    public void send(Message m) {
        m.sendingUid = sender;
        tasks.add(() -> ep.handler.handleMessage(m));
    }
    public static void deliver(int receivingUid) {
        sender = receivingUid;
        tasks.remove().run();
    }
}
