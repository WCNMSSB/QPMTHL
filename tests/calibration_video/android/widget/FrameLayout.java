package android.widget;
import android.content.Context;
import android.view.ViewGroup;
public class FrameLayout extends ViewGroup {
    public static class LayoutParams extends ViewGroup.LayoutParams {
        public int gravity,leftMargin,topMargin,rightMargin,bottomMargin;
        public LayoutParams(int w,int h) { super(w,h); }
        public LayoutParams(LayoutParams p) {
            super(p.width,p.height);gravity=p.gravity;leftMargin=p.leftMargin;topMargin=p.topMargin;
            rightMargin=p.rightMargin;bottomMargin=p.bottomMargin;
        }
        public int getMarginStart() { return leftMargin; }
        public int getMarginEnd() { return rightMargin; }
    }
    public FrameLayout(Context c) { super(c); }
}
