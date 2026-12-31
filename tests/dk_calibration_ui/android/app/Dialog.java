package android.app;
public class Dialog implements android.content.DialogInterface {
    public int shows,dismissals;
    public boolean showing,refused;
    public Runnable listener;
    public void setOnDismissListener(android.content.DialogInterface.OnDismissListener value) {
        listener=()->value.onDismiss(this);
    }
    public void show() {
        if (refused) throw new IllegalStateException("window unavailable");
        showing=true;
        ++shows;
    }
    public boolean isShowing() { return showing; }
    public void dismiss() {
        if (!showing) return;
        showing=false;
        ++dismissals;
        Runnable callback=listener;
        if (callback!=null) new android.os.Handler().post(callback);
    }
}
