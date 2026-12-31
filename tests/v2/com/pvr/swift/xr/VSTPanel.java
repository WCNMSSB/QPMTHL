package com.pvr.swift.xr;
public final class VSTPanel {
    public int overload,mode,avatar;
    public void showVST(int enter) { overload=1; mode=enter; }
    public void showVST(int fail,int arg) { overload=2; mode=fail; avatar=arg; }
}
