package com.pvr.swift.profile;

/** ABI for the existing preview event. Only the stock DEX creates and reports it. */
public class SwiftV2Event {
    public native SwiftV2Event addEventParam(String name,Object value);
    public native void report();
}
