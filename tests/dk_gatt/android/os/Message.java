package android.os;

public class Message {
    private final long due;
    final Runnable callback;
    public Message(long when, Runnable callback) { due=when; this.callback=callback; }
    public long getWhen() { return due; }
}
