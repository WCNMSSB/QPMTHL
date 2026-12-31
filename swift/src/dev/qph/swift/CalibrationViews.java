package dev.qph.swift;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;

/**
 * Keep the original Android bindings attached and animated, with a transparent
 * raster target for each PICO layer. The window itself must never draw a panel.
 * Android owns layout, gestures, text, accessibility, scrolling and Lottie.
 */
final class CalibrationViews extends FrameLayout implements Runnable {
    static final class Frame {
        final Bitmap pixels;
        final int revision;
        Frame(Bitmap image,int serial) { pixels=image; revision=serial; }
    }
    // Never mutate a bitmap being uploaded. If the consumer stalls, keep only
    // the newest complete frame. A frame with null pixels removes the layer.
    private static final class Slot {
        Frame next;
        Bitmap spare;
        synchronized void publish(Frame frame) {
            if (next!=null && next.pixels!=null) spare=next.pixels;
            next=frame;
        }
        synchronized Frame pull() {
            Frame result=next;
            next=null;
            return result;
        }
        synchronized Bitmap allocate(int w,int h) {
            Bitmap b=spare;
            spare=null;
            if (b==null || b.getWidth()!=w || b.getHeight()!=h)
                return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            b.eraseColor(0);
            return b;
        }
        synchronized void release(Bitmap bitmap) { spare=bitmap; }
        synchronized void clear() { next=null; spare=null; }
    }
    private final Slot[] slots={new Slot(),new Slot()};
    private final Runnable drawingFailed;
    private final ArrayList<View> front=new ArrayList<>();
    private View floor, pressed, hover;
    private final int[] revision={0,0};
    private final boolean[] visible={false,false};
    private boolean disposed, scheduled;
    private long down;
    private float lastX,lastY;
    CalibrationViews(CalibrationActivity activity) {
        this(activity,activity::drawingFailed);
    }
    CalibrationViews(android.app.Activity activity,Runnable failure) {
        super(activity);
        drawingFailed=failure;
        setClipChildren(false);
        setClipToPadding(false);
    }
    Frame pull(int index) { return slots[index].pull(); }
    void recycle(int index,Bitmap pixels) { slots[index].release(pixels); }
    private View top() { return front.isEmpty() ? null : front.get(front.size()-1); }

    void update(View view,int flags) {
        if (disposed) return;
        if (flags!=0 && flags!=16 && flags!=128) throw new IllegalArgumentException("Unknown VST layer");
        View prior=top(), oldFloor=floor;
        if (floor==view) floor=null;
        front.remove(view);
        if (flags==128) {
            if (floor!=null) removeView(floor);
            floor=view;
        }
        if (flags==16) front.add(view);
        if (prior!=top() || (flags==16 && prior==view)) {
            cancel();
            invalidateLayer(0);
        }
        if (oldFloor!=floor || (flags==128 && oldFloor==view)) invalidateLayer(1);
        if (view.getParent()==this) removeView(view);
        if (flags!=0) addView(view,new LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT));
        if (!scheduled && (top()!=null || floor!=null)) {
            scheduled=true;
            postOnAnimation(this);
        }
    }
    private void invalidateLayer(int slot) {
        revision[slot]++;
        visible[slot]=false;
        slots[slot].publish(new Frame(null,revision[slot]));
    }
    @Override protected void onMeasure(int w,int h) {
        // Match PICO's WRAP_CONTENT overlay measurement, independent of the
        // 2D launcher's bounds. Stock layouts contain the exact card dimensions.
        int bound=MeasureSpec.makeMeasureSpec(4096,MeasureSpec.AT_MOST);
        for (int i=0;i<getChildCount();i++) getChildAt(i).measure(bound,bound);
        setMeasuredDimension(MeasureSpec.getSize(w),MeasureSpec.getSize(h));
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        for (int i=0;i<getChildCount();i++) {
            View v=getChildAt(i);
            v.layout(0,0,v.getMeasuredWidth(),v.getMeasuredHeight());
        }
    }
    @Override protected void dispatchDraw(Canvas window) {
        if (!window.isHardwareAccelerated()) return;
        // TextureView needs a real hardware traversal to create/update its
        // SurfaceTexture. Keep the Android window transparent while XR displays
        // the captured card, including the copied real video pixels.
        int saved=window.saveLayerAlpha(null,0);
        super.dispatchDraw(window);
        window.restoreToCount(saved);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) { return false; }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) { return false; }

    private void capture(int slot,View view) {
        if (!drawable(view)) {
            if (visible[slot]) {
                if (slot==0) cancel();
                invalidateLayer(slot);
            }
            return;
        }
        int w=view.getWidth(),h=view.getHeight();
        int serial=revision[slot];
        float scale=Math.min(2f,1280f/Math.max(w,h));
        int bw=Math.max(1,Math.round(w*scale)), bh=Math.max(1,Math.round(h*scale));
        Bitmap bitmap=slots[slot].allocate(bw,bh);
        Canvas canvas=new Canvas(bitmap);
        canvas.scale((float)bw/w,(float)bh/h);
        CalibrationVideo.prepare(view);
        drawChild(canvas,view,SystemClock.uptimeMillis());
        canvas.setBitmap(null);
        if (disposed || serial!=revision[slot]) return;
        visible[slot]=true;
        slots[slot].publish(new Frame(bitmap,serial));
    }
    private boolean drawable(View view) {
        return view!=null && view.getParent()==this && view.isAttachedToWindow() &&
                view.getVisibility()==VISIBLE && view.getWidth()>0 && view.getHeight()>0;
    }
    @Override public void run() {
        scheduled=false;
        if (disposed) return;
        try {
            capture(0,top());
            capture(1,floor);
            postInvalidateOnAnimation();
        } catch (RuntimeException | OutOfMemoryError failure) {
            Log.e("QPH-Cal","capture_failed "+failure.getClass().getSimpleName());
            drawingFailed.run();
            return;
        }
        if (!disposed && !scheduled && (top()!=null || floor!=null)) {
            scheduled=true;
            postOnAnimationDelayed(this,24);
        }
    }

    private void event(View target,int action,float x,float y,boolean mouse) {
        long now=SystemClock.uptimeMillis();
        MotionEvent event=MotionEvent.obtain(mouse ? now : down,now,action,x,y,0);
        try {
            event.setSource(mouse ? InputDevice.SOURCE_MOUSE : InputDevice.SOURCE_TOUCHSCREEN);
            if (mouse) target.dispatchGenericMotionEvent(event);
            else target.dispatchTouchEvent(event);
        } finally { event.recycle(); }
    }
    private void cancel() {
        View old=pressed;
        pressed=null;
        if (old!=null) event(old,MotionEvent.ACTION_CANCEL,lastX,lastY,false);
        old=hover;
        hover=null;
        if (old!=null) event(old,MotionEvent.ACTION_HOVER_EXIT,lastX,lastY,true);
    }
    void pointer(int serial,int action,float u,float v) {
        View target=top();
        if (disposed || serial!=revision[0] || target==null || !visible[0]) return;
        if (action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_HOVER_EXIT ||
                !(u>=0 && u<1 && v>=0 && v<1) || !drawable(target)) {
            cancel();
            return;
        }
        float x=u*target.getWidth(),y=v*target.getHeight();
        lastX=x;
        lastY=y;
        if (action==MotionEvent.ACTION_HOVER_MOVE && pressed==null) {
            if (hover!=target) {
                hover=target;
                event(target,MotionEvent.ACTION_HOVER_ENTER,x,y,true);
            }
            if (hover==target) event(target,action,x,y,true);
        } else if (action==MotionEvent.ACTION_DOWN && pressed==null) {
            cancel();
            if (disposed || serial!=revision[0] || target!=top() || !drawable(target)) return;
            down=SystemClock.uptimeMillis();
            pressed=target;
            event(target,action,x,y,false);
        } else if (pressed==target && (action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP)) {
            if (action==MotionEvent.ACTION_UP) pressed=null;
            event(target,action,x,y,false);
        }
    }
    void dispose() {
        if (disposed) return;
        disposed=true;
        removeCallbacks(this);
        cancel();
        for (View view:front) CalibrationVideo.dispose(view);
        if (floor!=null) CalibrationVideo.dispose(floor);
        front.clear();
        floor=null;
        removeAllViews();
        for (Slot slot:slots) slot.clear();
    }
}
