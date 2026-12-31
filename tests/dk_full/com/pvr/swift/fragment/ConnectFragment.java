package com.pvr.swift.fragment;
import android.app.Activity;
import android.view.View;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Fragment attachment and visibility are OS fixtures. DkEntry reflection
 * calls back into the signed PvrSwift methods through TrackerClicks. */
public final class ConnectFragment {
    public final View button=new View();
    public final Activity screen;
    public boolean visible;
    public BooleanSupplier missing;
    public IntConsumer open;
    public ConnectFragment(Activity host) { screen=host; }
    public Activity getActivity() { return screen; }
    public boolean isResumed() { return visible; }
    private boolean needShowDialog() { return missing.getAsBoolean(); }
    private void setUpCalibrate(int card) { open.accept(card); }
}
