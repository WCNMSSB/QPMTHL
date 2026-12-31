package android.os;
public class Message {
    public Messenger replyTo;
    public int what, arg1, arg2, sendingUid;
    private Bundle data;
    public void setData(Bundle value) { data = value; }
    public Bundle peekData() { return data; }
    public static Message obtain(Handler handler, int code) { return obtain(handler, code, 0, 0); }
    public static Message obtain(Handler handler, int code, int value, int samples) {
        Message m = new Message();
        m.what = code;
        m.arg1 = value;
        m.arg2 = samples;
        return m;
    }
}
