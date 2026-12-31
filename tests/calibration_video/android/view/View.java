package android.view;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
public class View {
    public static final int VISIBLE=0,INVISIBLE=4,GONE=8,IMPORTANT_FOR_ACCESSIBILITY_NO=2;
    public final Context context;
    public ViewGroup parent;
    private ViewGroup.LayoutParams params;
    private int left,top,right,bottom,visibility,scrollX,scrollY;
    private Rect clip;
    private final float[] values={0,0,1,1,0,0,0,1280,0,0,0,0,1};
    public int detached;
    public View(Context value) { context=value; }
    public Context getContext() { return context; }
    public ViewParent getParent() { return parent; }
    public ViewGroup.LayoutParams getLayoutParams() { return params; }
    public void setLayoutParams(ViewGroup.LayoutParams value) { params=value; }
    public void layout(int l,int t,int r,int b) { left=l;top=t;right=r;bottom=b; }
    public int getLeft() { return left; } public int getTop() { return top; }
    public int getRight() { return right; } public int getBottom() { return bottom; }
    public int getWidth() { return right-left; } public int getHeight() { return bottom-top; }
    public int getVisibility() { return visibility; } public void setVisibility(int v) { visibility=v; }
    public int getScrollX() { return scrollX; } public void setScrollX(int v) { scrollX=v; }
    public int getScrollY() { return scrollY; } public void setScrollY(int v) { scrollY=v; }
    public Rect getClipBounds() { return clip; } public void setClipBounds(Rect value) { clip=value; }
    public float getPivotX() { return values[0]; } public void setPivotX(float v) { values[0]=v; }
    public float getPivotY() { return values[1]; } public void setPivotY(float v) { values[1]=v; }
    public float getScaleX() { return values[2]; } public void setScaleX(float v) { values[2]=v; }
    public float getScaleY() { return values[3]; } public void setScaleY(float v) { values[3]=v; }
    public float getRotation() { return values[4]; } public void setRotation(float v) { values[4]=v; }
    public float getRotationX() { return values[5]; } public void setRotationX(float v) { values[5]=v; }
    public float getRotationY() { return values[6]; } public void setRotationY(float v) { values[6]=v; }
    public float getCameraDistance() { return values[7]; } public void setCameraDistance(float v) { values[7]=v; }
    public float getTranslationX() { return values[8]; } public void setTranslationX(float v) { values[8]=v; }
    public float getTranslationY() { return values[9]; } public void setTranslationY(float v) { values[9]=v; }
    public float getElevation() { return values[10]; } public void setElevation(float v) { values[10]=v; }
    public float getTranslationZ() { return values[11]; } public void setTranslationZ(float v) { values[11]=v; }
    public float getAlpha() { return values[12]; } public void setAlpha(float v) { values[12]=v; }
    public void setImportantForAccessibility(int value) { assert value==2; }
    public void setFocusable(boolean value) { assert !value; }
    public void setClickable(boolean value) { assert !value; }
    protected void onDraw(Canvas canvas) {}
    protected void onDetachedFromWindow() { ++detached; }
    public void detach() { onDetachedFromWindow(); }
    public void draw(Canvas canvas) {
        if (visibility!=VISIBLE || getAlpha()<=0) return;
        float[] saved=canvas.save();
        canvas.translate(left+getTranslationX(),top+getTranslationY());
        canvas.translate(getPivotX(),getPivotY());
        canvas.scale(getScaleX(),getScaleY());
        canvas.translate(-getPivotX(),-getPivotY());
        canvas.alpha*=getAlpha();
        if (clip!=null) canvas.clip(clip);
        onDraw(canvas);
        canvas.restore(saved);
    }
}
