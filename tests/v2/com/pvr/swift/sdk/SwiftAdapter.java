package com.pvr.swift.sdk;
public final class SwiftAdapter {
    public static int state=-1,reads;
    public static int feet;
    public static float foot=-10f;
    public static boolean unavailable;
    public float getFootPositionY() {
        feet++;
        if (unavailable) throw new UnsatisfiedLinkError();
        return foot;
    }
    private static final SwiftAdapter SDK=new SwiftAdapter();
    public static SwiftAdapter getAdapter() { return SDK; }
    public int getSwiftCalibState() { ++reads; return state; }
}
