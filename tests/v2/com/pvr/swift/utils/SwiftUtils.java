package com.pvr.swift.utils;
public final class SwiftUtils {
    public static final SwiftUtils INSTANCE=new SwiftUtils();
    public static int error=1,reads;
    public int getCalibrationErrorCode() { ++reads; return error; }
}
