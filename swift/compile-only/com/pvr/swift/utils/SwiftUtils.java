package com.pvr.swift.utils;

/** Compile-time ABI only. Swift's device checks run in the original DEX. */
public final class SwiftUtils {
    public static SwiftUtils INSTANCE;
    public native int getCalibrationErrorCode();
}
