package android.view;
import java.util.ArrayList;
public class ViewGroup extends View implements ViewParent {
    public static class LayoutParams {
        public int width,height;
        public LayoutParams(int w,int h) { width=w;height=h; }
    }
    private final ArrayList<View> children=new ArrayList<>();
    public int getChildCount() { return children.size(); }
    public View getChildAt(int index) { return children.get(index); }
    public void addView(View child) { children.add(child);child.parent=this; }
}
