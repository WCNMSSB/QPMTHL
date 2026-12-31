package android.view;

public class View {
    public void postInvalidateOnAnimation() {}
    public static final class MeasureSpec {
        public static int makeMeasureSpec(int size,int mode) { return size|mode; }
        public static int getSize(int spec) { return spec&0x3fffffff; }
    }
    public int w=400,h=240;
    public ViewParent parent;
    public ViewParent getParent() { return parent; }
    public int getVisibility() { return visible?0:8; }
    public int getWidth() { return w; }
    public int getHeight() { return h; }
    public int getMeasuredWidth() { return w; }
    public int getMeasuredHeight() { return h; }
    public void setMeasuredDimension(int width,int height) { w=width; h=height; }
    public void measure(int width,int height) {
        assert MeasureSpec.getSize(width)==4096 && MeasureSpec.getSize(height)==4096;
    }
    public void layout(int l,int t,int r,int b) {
        assert l==0 && t==0 && r==w && b==h;
    }
    public boolean dispatchGenericMotionEvent(MotionEvent event) { throw new AssertionError(); }
    public boolean dispatchTouchEvent(MotionEvent event) { throw new AssertionError(); }
    public interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View view);
        void onViewDetachedFromWindow(View view);
    }
    public OnAttachStateChangeListener listener;
    public final ViewTreeObserver observer=new ViewTreeObserver();
    public android.content.Context context;
    public boolean attached=true,visible=true,focused=true,inside=true;
    public android.content.Context getContext() { return context; }
    public void addOnAttachStateChangeListener(OnAttachStateChangeListener l) { assert listener==null; listener=l; }
    public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l) { assert listener==l; listener=null; }
    public boolean isAttachedToWindow() { return attached; }
    public boolean isShown() { return visible; }
    public boolean hasWindowFocus() { return focused; }
    public boolean getGlobalVisibleRect(android.graphics.Rect bounds) { return inside; }
    public ViewTreeObserver getViewTreeObserver() { return observer; }
    public View findViewById(int id) {
        assert id==android.R.id.message;
        return this;
    }
}
