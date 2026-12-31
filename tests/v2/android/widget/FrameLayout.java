package android.widget;

import android.view.ViewGroup;

public class FrameLayout extends ViewGroup {
    public static class LayoutParams extends ViewGroup.LayoutParams {
        public LayoutParams(int width,int height) { super(width,height); }
    }
    public FrameLayout(android.content.Context ctx) { context=ctx; }
}
