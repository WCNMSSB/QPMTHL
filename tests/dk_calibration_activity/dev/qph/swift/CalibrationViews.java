package dev.qph.swift;
import android.app.Activity;
import android.graphics.Bitmap;
import android.view.View;
final class CalibrationViews extends View {
    static final class Frame {
        final Bitmap pixels=null;
        final int revision=1;
    }
    static boolean failUpdate;
    final Runnable failed;
    int disposals,pointers,lastAction;
    View panel;
    CalibrationViews(Activity owner,Runnable failure) { failed=failure; }
    void update(View view,int flags) {
        if (failUpdate) throw new IllegalStateException("view unavailable");
        assert flags==16;
        panel=view;
    }
    Frame pull(int slot) { return new Frame(); }
    void recycle(int slot,Bitmap bitmap) {}
    void pointer(int serial,int action,float u,float v) { ++pointers; lastAction=action; }
    void dispose() { ++disposals; }
}
