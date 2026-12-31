package android.widget;
public class TextView extends android.view.View {
    private CharSequence text="保持站立";
    public CharSequence getText() { return text; }
    public void setText(CharSequence value) { text=value; }
    public void setText(int id) { text=Integer.toHexString(id); }
}
