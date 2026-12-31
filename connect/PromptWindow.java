package dev.qph.connect;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import java.util.WeakHashMap;

/** Fit the original single-card prompts to their current Android window. */
public final class PromptWindow {
    // Weak keys and Boolean values cannot keep a View or its Activity alive.
    // The installed listeners are owned by the two Views themselves.
    private static final WeakHashMap<View,Boolean> installed=new WeakHashMap<>();

    private PromptWindow() {}

    public static void fitPrompt(Activity activity) {
        if (activity==null) return;
        String name=activity.getClass().getName();
        if (!name.equals("com.picovr.picostreamassistant.ui.ControllerRemindActivity") &&
                !name.equals("com.picoxr.streaming.deviceservice.ui.activity.SwiftCalibratingTipsActivity") &&
                !name.equals("com.picoxr.streaming.deviceservice.ui.activity.StreamAuthorityActivity")) return;
        View content=activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return;
        ViewGroup container=(ViewGroup)content;
        if (container.getChildCount()!=1 || !(container.getChildAt(0) instanceof ViewGroup)) return;
        boolean authority=name.equals("com.picoxr.streaming.deviceservice.ui.activity.StreamAuthorityActivity");
        ViewGroup first=(ViewGroup)container.getChildAt(0);
        ViewGroup root;
        View card;
        if (authority) {
            // res/AT.xml is itself the fixed-size card. Its four original
            // controls distinguish it from the two prompts with a wrapper.
            if (!authorityCard(first)) return;
            root=container;
            card=first;
        } else {
            if (first.getChildCount()!=1) return;
            root=first;
            card=first.getChildAt(0);
        }
        if (card==null || installed.containsKey(root)) return;
        installed.put(root,Boolean.TRUE);
        Fit fit=new Fit(root,card,authority);
        root.addOnLayoutChangeListener(fit);
        card.addOnLayoutChangeListener(fit);
        root.addOnAttachStateChangeListener(fit);
        card.addOnAttachStateChangeListener(fit);
        fit.update();
    }

    private static boolean authorityCard(ViewGroup card) {
        if (!card.getClass().getName().equals("androidx.constraintlayout.widget.ConstraintLayout") ||
                card.getId()!=0x7f0901d5 || card.getChildCount()!=4 || card.getLayoutParams()==null ||
                card.getLayoutParams().width<=0 || card.getLayoutParams().height<=0) return false;
        final int[] ids={0x7f09025f,0x7f0900ad,0x7f0900ab,0x7f090058};
        for (int i=0;i<ids.length;i++) if (card.getChildAt(i).getId()!=ids[i]) return false;
        return true;
    }

    private static final class Fit implements View.OnLayoutChangeListener,View.OnAttachStateChangeListener {
        private final ViewGroup root;
        private final View card;
        private final boolean authority;
        Fit(ViewGroup parent,View child,boolean auth) { root=parent; card=child; authority=auth; }

        private void update() {
            if (!root.isAttachedToWindow() || !card.isAttachedToWindow() || card.getParent()!=root ||
                    root.getChildCount()!=1 || root.getChildAt(0)!=card) return;
            if (authority && !authorityCard((ViewGroup)card)) return;
            int width=root.getWidth(),height=root.getHeight(),cw=card.getWidth(),ch=card.getHeight();
            if (width<=0 || height<=0 || cw<=0 || ch<=0) return;
            float density=root.getResources().getDisplayMetrics().density;
            if (!Float.isFinite(density) || density<=0) return;
            double margin=16.0*density;
            double left=root.getPaddingLeft()+margin,top=root.getPaddingTop()+margin;
            double availableWidth=(double)width-root.getPaddingRight()-margin-left;
            double availableHeight=(double)height-root.getPaddingBottom()-margin-top;
            if (availableWidth<=0 || availableHeight<=0) return;
            double scale=Math.min(availableWidth/cw,availableHeight/ch);
            double x=left+(availableWidth-cw*scale)*.5-card.getLeft();
            double y=top+(availableHeight-ch*scale)*.5-card.getTop();
            float factor=(float)scale,tx=(float)x,ty=(float)y;
            if (!Float.isFinite(factor) || factor<=0 || !Float.isFinite(tx) || !Float.isFinite(ty)) return;
            card.setPivotX(0);
            card.setPivotY(0);
            card.setScaleX(factor);
            card.setScaleY(factor);
            card.setTranslationX(tx);
            card.setTranslationY(ty);
        }

        @Override public void onLayoutChange(View view,int left,int top,int right,int bottom,
                int oldLeft,int oldTop,int oldRight,int oldBottom) { update(); }
        @Override public void onViewAttachedToWindow(View view) { update(); }
        @Override public void onViewDetachedFromWindow(View view) {}
    }
}
