package android.view;
public final class ViewTreeObserver {
    public interface OnWindowFocusChangeListener { void onWindowFocusChanged(boolean focus); }
    public OnWindowFocusChangeListener listener;
    public boolean isAlive() { return true; }
    public void addOnWindowFocusChangeListener(OnWindowFocusChangeListener l) {
        assert listener==null; listener=l;
    }
    public void removeOnWindowFocusChangeListener(OnWindowFocusChangeListener l) {
        assert listener==null || listener==l;
        listener=null;
    }
}
