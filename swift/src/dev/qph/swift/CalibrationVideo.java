package dev.qph.swift;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.Log;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** Supply MovieView's real video pixels to its normal software View drawing.
 * The original TextureView and listener continue to own hardware playback.
 */
final class CalibrationVideo {
    private static final WeakHashMap<TextureView,WeakReference<Mirror>> mirrors=new WeakHashMap<>();

    private static boolean movie(ViewGroup parent) {
        return parent instanceof FrameLayout &&
                parent.getClass().getName().equals("com.pvr.swift.view.MovieView");
    }

    /** Run on the UI thread before the stock card is drawn into its Bitmap. */
    static void prepare(View root) {
        if (!(root instanceof ViewGroup)) return;
        ViewGroup group=(ViewGroup)root;
        for (int i=group.getChildCount()-1;i>=0;--i) {
            View child=group.getChildAt(i);
            if (child instanceof Mirror) {
                Mirror mirror=(Mirror)child;
                TextureView source=mirror.source.get();
                if (source==null || source.getParent()!=group) {
                    group.removeView(mirror);
                    mirror.release();
                    forget(source,mirror);
                }
                continue;
            }
            if (child instanceof TextureView && movie(group) &&
                    child.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                TextureView texture=(TextureView)child;
                WeakReference<Mirror> link=mirrors.get(texture);
                Mirror mirror=link==null ? null : link.get();
                if (mirror==null || mirror.getParent()!=group) {
                    if (mirror!=null) {
                        if (mirror.getParent() instanceof ViewGroup)
                            ((ViewGroup)mirror.getParent()).removeView(mirror);
                        mirror.release();
                    }
                    mirror=new Mirror(texture);
                    // MovieView's TextureView is created without an id or a
                    // stored child index. Keep it attached and preserve order.
                    group.addView(mirror,i+1,new FrameLayout.LayoutParams(
                            (FrameLayout.LayoutParams)child.getLayoutParams()));
                    mirrors.put(texture,new WeakReference<>(mirror));
                }
                mirror.sync(texture);
            } else prepare(child);
        }
    }

    static void dispose(View root) {
        if (!(root instanceof ViewGroup)) return;
        ViewGroup group=(ViewGroup)root;
        for (int i=group.getChildCount()-1;i>=0;--i) {
            View child=group.getChildAt(i);
            if (child instanceof Mirror) {
                Mirror mirror=(Mirror)child;
                group.removeView(mirror);
                mirror.release();
                forget(mirror.source.get(),mirror);
            } else dispose(child);
        }
    }

    private static void forget(TextureView source,Mirror mirror) {
        WeakReference<Mirror> link=mirrors.get(source);
        if (link!=null && link.get()==mirror) mirrors.remove(source);
    }

    private static final class Mirror extends View {
        final WeakReference<TextureView> source;
        private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
        private Bitmap pixels;
        private boolean reported;

        Mirror(TextureView texture) {
            super(texture.getContext());
            source=new WeakReference<>(texture);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setFocusable(false);
            setClickable(false);
        }

        void sync(TextureView texture) {
            FrameLayout.LayoutParams original=(FrameLayout.LayoutParams)texture.getLayoutParams();
            FrameLayout.LayoutParams current=(FrameLayout.LayoutParams)getLayoutParams();
            if (original.width!=current.width || original.height!=current.height ||
                    original.gravity!=current.gravity || original.leftMargin!=current.leftMargin ||
                    original.topMargin!=current.topMargin || original.rightMargin!=current.rightMargin ||
                    original.bottomMargin!=current.bottomMargin ||
                    original.getMarginStart()!=current.getMarginStart() ||
                    original.getMarginEnd()!=current.getMarginEnd())
                setLayoutParams(new FrameLayout.LayoutParams(original));
            layout(texture.getLeft(),texture.getTop(),texture.getRight(),texture.getBottom());
            setVisibility(texture.getVisibility());
            setPivotX(texture.getPivotX());
            setPivotY(texture.getPivotY());
            setScaleX(texture.getScaleX());
            setScaleY(texture.getScaleY());
            setRotation(texture.getRotation());
            setRotationX(texture.getRotationX());
            setRotationY(texture.getRotationY());
            setCameraDistance(texture.getCameraDistance());
            setTranslationX(texture.getTranslationX());
            setTranslationY(texture.getTranslationY());
            setElevation(texture.getElevation());
            setTranslationZ(texture.getTranslationZ());
            setAlpha(texture.getAlpha());
            setScrollX(texture.getScrollX());
            setScrollY(texture.getScrollY());
            setClipBounds(texture.getClipBounds());
        }

        @Override protected void onDraw(Canvas canvas) {
            // Hardware traversal must reach the original TextureView so Android
            // creates its SurfaceTexture and MediaPlayer can prepare/start.
            if (canvas.isHardwareAccelerated()) return;
            TextureView texture=source.get();
            if (texture==null || texture.getParent()!=getParent() || !texture.isAvailable() ||
                    texture.getVisibility()!=VISIBLE || texture.getAlpha()<=0 ||
                    getWidth()<=0 || getHeight()<=0) return;
            try {
                if (pixels==null || pixels.isRecycled() || pixels.getWidth()!=getWidth() ||
                        pixels.getHeight()!=getHeight()) {
                    release();
                    pixels=Bitmap.createBitmap(getWidth(),getHeight(),Bitmap.Config.ARGB_8888);
                }
                // A failed copy must never leave the previous video's pixels.
                pixels.eraseColor(0);
                Bitmap frame=texture.getBitmap(pixels);
                if (frame!=null) canvas.drawBitmap(frame,0,0,paint);
                reported=false;
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                release();
                if (!reported) Log.w("QPH-Cal","video_frame_unavailable");
                reported=true;
            }
        }

        void release() {
            if (pixels!=null && !pixels.isRecycled()) pixels.recycle();
            pixels=null;
        }
        @Override protected void onDetachedFromWindow() {
            release();
            super.onDetachedFromWindow();
        }
    }
}
