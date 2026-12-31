package com.pvr.swift.sdk;

/** Compile-time ABI only. Do not replace Swift's calibration state. */
public class SwiftAdapter {
    public static native SwiftAdapter getAdapter();
    public native int getSwiftCalibState();
    public native float getFootPositionY();
}
