package android.view;

import android.graphics.Canvas;
import java.util.ArrayList;

public class ViewGroup extends View implements ViewParent {
    public static class LayoutParams {
        public LayoutParams(int w,int h) { assert w==-2 && h==-2; }
    }
    private final ArrayList<View> children=new ArrayList<>();
    public void setClipChildren(boolean value) { assert !value; }
    public void setClipToPadding(boolean value) { assert !value; }
    public void addView(View child,LayoutParams params) {
        assert child.parent==null;
        child.parent=this;
        children.add(child);
    }
    public void removeView(View child) { assert children.remove(child); child.parent=null; }
    public void removeAllViews() { while (!children.isEmpty()) removeView(children.get(0)); }
    public int getChildCount() { return children.size(); }
    public View getChildAt(int index) { return children.get(index); }
    public boolean drawChild(Canvas canvas,View child,long time) {
        assert child.parent==this && child.attached && time>0;
        assert Math.abs(child.w*canvas.sx-canvas.target.width)<.01f;
        assert Math.abs(child.h*canvas.sy-canvas.target.height)<.01f;
        ++canvas.target.draws;
        return false; // No further Android animation required.
    }
    public Runnable pending;
    public void postOnAnimation(Runnable action) { assert pending==null; pending=action; }
    public void postOnAnimationDelayed(Runnable action,long ms) { assert ms==24; postOnAnimation(action); }
    public boolean removeCallbacks(Runnable action) {
        if (action!=pending) return false;
        pending=null;
        return true;
    }
    public void drawNext() {
        Runnable task=pending;
        pending=null;
        task.run();
    }
}
