package android.app;
public class Service extends android.content.Context {
    public int active,finished;
    public void startForeground(int id, Notification notification, int type) {
        assert id>0 && type==16 && notification!=null;
        if (deny) throw new SecurityException();
        ++active;
    }
    public void stopSelf(int id) { ++finished; }
    public void onDestroy() {}
}
