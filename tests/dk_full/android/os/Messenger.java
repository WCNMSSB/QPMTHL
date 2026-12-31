package android.os;
public class Messenger {
    private static class Endpoint implements IBinder {
        final Handler handler;
        final int uid;
        Endpoint(Handler h) {
            handler=h;
            String name=h.getClass().getName();
            if (name.startsWith("dev.qph.swift.DkVrService$")) uid=42;
            else if (name.startsWith("dev.qph.connect.DkSession$")) uid=73;
            else throw new AssertionError(name);
        }
    }
    private final Endpoint ep;
    public static final int[] delivered=new int[8];
    public Messenger(Handler h) { ep=new Endpoint(h); }
    public Messenger(IBinder b) { ep=(Endpoint)b; }
    public IBinder getBinder() { return ep; }
    @Override public boolean equals(Object o) { return o instanceof Messenger && ((Messenger)o).ep==ep; }
    @Override public int hashCode() { return System.identityHashCode(ep); }
    public void send(Message m) {
        m.sendingUid=ep.uid==42?73:42;
        ep.handler.post(()->{ ++delivered[m.what];ep.handler.handleMessage(m); });
    }
}
