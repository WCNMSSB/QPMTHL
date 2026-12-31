package android.view;
import android.content.res.Resources;
import java.util.ArrayList;
public class View {
    public interface OnClickListener { void onClick(View view); }
    public interface OnLayoutChangeListener {
        void onLayoutChange(View view,int left,int top,int right,int bottom,
                int oldLeft,int oldTop,int oldRight,int oldBottom);
    }
    public interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View view);
        void onViewDetachedFromWindow(View view);
    }
    public final ArrayList<OnLayoutChangeListener> layouts=new ArrayList<>();
    public final ArrayList<OnAttachStateChangeListener> attachments=new ArrayList<>();
    public final Resources resources=new Resources();
    public ViewGroup parent;
    public boolean clickable=true,focusable=true;
    public int accessibility=1,transforms;
    public int layoutCalls;
    private int id;
    private ViewGroup.LayoutParams params;
    private OnClickListener click;
    private boolean attached;
    private int left,top,right,bottom,pl,pt,pr,pb;
    private float scaleX=1,scaleY=1,pivotX=17,pivotY=19,translationX,translationY;
    public Resources getResources() { return resources; }
    public int getId() { return id; }
    public void setId(int value) { id=value; }
    public ViewGroup.LayoutParams getLayoutParams() { return params; }
    public void setLayoutParams(ViewGroup.LayoutParams value) { params=value; }
    public void setOnClickListener(OnClickListener value) { click=value; }
    public boolean performClick() { if (click==null) return false;click.onClick(this);return true; }
    public ViewParent getParent() { return parent; }
    public int getLeft() { return left; }
    public int getTop() { return top; }
    public int getWidth() { return right-left; }
    public int getHeight() { return bottom-top; }
    public int getPaddingLeft() { return pl; }
    public int getPaddingTop() { return pt; }
    public int getPaddingRight() { return pr; }
    public int getPaddingBottom() { return pb; }
    public void setPadding(int l,int t,int r,int b) { pl=l;pt=t;pr=r;pb=b; }
    public boolean isAttachedToWindow() { return attached; }
    public void attach(boolean value) {
        if (attached==value) return;
        attached=value;
        for (OnAttachStateChangeListener listener:new ArrayList<>(attachments))
            if (value) listener.onViewAttachedToWindow(this);
            else listener.onViewDetachedFromWindow(this);
    }
    public void layout(int l,int t,int r,int b) {
        ++layoutCalls;
        int ol=left,ot=top,or=right,ob=bottom;
        left=l;top=t;right=r;bottom=b;
        for (OnLayoutChangeListener listener:new ArrayList<>(layouts))
            listener.onLayoutChange(this,l,t,r,b,ol,ot,or,ob);
    }
    public void addOnLayoutChangeListener(OnLayoutChangeListener listener) { layouts.add(listener); }
    public void addOnAttachStateChangeListener(OnAttachStateChangeListener listener) { attachments.add(listener); }
    public void setPivotX(float value) { pivotX=value;++transforms; }
    public void setPivotY(float value) { pivotY=value;++transforms; }
    public void setScaleX(float value) { scaleX=value;++transforms; }
    public void setScaleY(float value) { scaleY=value;++transforms; }
    public void setTranslationX(float value) { translationX=value;++transforms; }
    public void setTranslationY(float value) { translationY=value;++transforms; }
    public float getPivotX() { return pivotX; }
    public float getPivotY() { return pivotY; }
    public float getScaleX() { return scaleX; }
    public float getScaleY() { return scaleY; }
    public float getTranslationX() { return translationX; }
    public float getTranslationY() { return translationY; }
    public void requestLayout() { throw new AssertionError("Prompt must use the existing layout"); }
}
