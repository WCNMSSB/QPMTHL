package com.pvr.swift.xr;

/** Compile-time ABI only. Never included in the bridge DEX. */
public class VSTPanel {
    public static native VSTPanel getInstance();
    public native void showVST(int enterMode);
    public native void showVST(int failMode, int avatarMode);
    public native void hideVST(int reason);
}
