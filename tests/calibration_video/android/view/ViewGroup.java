package android.view;
import android.content.Context;
import android.graphics.Canvas;
import java.util.ArrayList;
public class ViewGroup extends View implements ViewParent {
    public static class LayoutParams {
        public int width,height;
        public LayoutParams(int w,int h) { width=w;height=h; }
    }
    private final ArrayList<View> children=new ArrayList<>();
    public ViewGroup(Context c) { super(c); }
    public int getChildCount() { return children.size(); }
    public View getChildAt(int i) { return children.get(i); }
    public void addView(View v,int index,LayoutParams params) {
        assert v.parent==null;
        children.add(index,v);v.parent=this;v.setLayoutParams(params);
    }
    public void addView(View v,LayoutParams params) { addView(v,children.size(),params); }
    public void removeView(View v) { assert children.remove(v);v.parent=null;v.detach(); }
    @Override protected void onDraw(Canvas c) {
        float[] saved=c.save();c.translate(-getScrollX(),-getScrollY());
        for (View child:children) child.draw(c);
        c.restore(saved);
    }
}
