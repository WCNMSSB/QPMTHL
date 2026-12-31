package dev.qph.swift;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import java.util.Map;
import java.util.WeakHashMap;

/** Main looper only. Reuse PvrSwift's original identification light on the
 * V1 card owning this exact logo. Never change the adapter or its listeners. */
final class DkIdentify {
    private static final int LIGHT=0x7f0800b0;
    private static final Map<ImageView,String> bound=new WeakHashMap<>();
    private static Pulse current;

    static void bind(ImageView icon,String address) {
        if (icon==null) return;
        if (current!=null && current.icon==icon && !current.address.equals(address)) hide();
        if (address==null) bound.remove(icon);
        else bound.put(icon,address);
    }
    static void disconnected(String address) {
        if (current!=null && current.address.equals(address)) hide();
        bound.values().removeIf(address::equals);
    }
    static void hide() {
        Pulse old=current;
        current=null;
        if (old!=null) old.animation.cancel();
    }
    static boolean show(String address) {
        hide();
        for (Map.Entry<ImageView,String> entry:bound.entrySet()) {
            ImageView icon=entry.getKey();
            if (!address.equals(entry.getValue()) || icon==null || !icon.isAttachedToWindow()
                    || !icon.isShown() || !(icon.getParent() instanceof View)) continue;
            View card=(View)icon.getParent();
            if (card.getWidth()<=0 || card.getHeight()<=0) continue;
            try {
                current=new Pulse(icon,address,card);
                current.start();
                return true;
            } catch (RuntimeException unavailable) {
                hide();
                return false;
            }
        }
        return false;
    }

    private static final class Pulse extends AnimatorListenerAdapter {
        final ImageView icon;
        final String address;
        final View card;
        final Drawable glow;
        final ValueAnimator animation=ValueAnimator.ofInt(0,1300);
        final PathInterpolator curve=new PathInterpolator(.23f,1f,.32f,1f);

        Pulse(ImageView icon,String address,View card) {
            this.icon=icon;
            this.address=address;
            this.card=card;
            glow=card.getContext().getDrawable(LIGHT).mutate();
        }
        void start() {
            animation.setDuration(1300);
            animation.setRepeatCount(1);
            animation.setInterpolator(new LinearInterpolator());
            animation.addListener(this);
            animation.addUpdateListener(a->{
                if (current!=this || !icon.isAttachedToWindow() || !icon.isShown()
                        || icon.getParent()!=card || !address.equals(bound.get(icon))) {
                    a.cancel();
                    return;
                }
                int ms=(Integer)a.getAnimatedValue();
                float alpha=ms<600 ? curve.getInterpolation(ms/600f) :
                        ms<700 ? 1f : 1f-curve.getInterpolation((ms-700)/600f);
                glow.setAlpha(Math.round(255*alpha));
            });
            glow.setBounds(0,0,card.getWidth(),card.getHeight());
            glow.setAlpha(0);
            card.getOverlay().add(glow);
            animation.start();
        }
        @Override public void onAnimationEnd(Animator animator) {
            card.getOverlay().remove(glow);
            if (current==this) current=null;
        }
    }
}
