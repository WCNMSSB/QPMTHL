package android.view;
public class View {
    public ViewGroup parent;
    public boolean enabled=true;
    public interface OnClickListener { void onClick(View button); }
    public OnClickListener click;
    public void setOnClickListener(OnClickListener listener) { click=listener; }
    public int background;
    public void setBackgroundResource(int id) { background=id; }
    public void setEnabled(boolean enabled) { this.enabled=enabled; }
    public View findViewById(int id) { return null; }
    public ViewParent getParent() { return parent; }
}
