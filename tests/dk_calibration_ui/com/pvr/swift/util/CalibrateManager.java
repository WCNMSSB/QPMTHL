package com.pvr.swift.util;
public final class CalibrateManager {
    private boolean mFinishFlag;
    private final android.app.Activity mContext=new android.app.Activity();
    public final android.widget.TextView guide=new android.widget.TextView();
    public final android.widget.TextView start=new android.widget.TextView();
    public final android.widget.ImageView note=new android.widget.ImageView();
    private final android.view.View mCalibrateStand=new android.view.View() {
        @Override public android.view.View findViewById(int id) {
            if (id==0x7f09008c) return guide;
            if (id==0x7f090093) return start;
            if (id==0x7f090092) return note;
            throw new AssertionError(id);
        }
    };
    private final android.view.View mCalibrateView=new android.view.View();
    public final android.app.Dialog dialog=new android.app.Dialog();
    public int flows,finishes,dismissed;
    public CalibrateManager() { dialog.listener=()->showCalibrateDialog$lambda_2(this,null); }
    private void qph$startFlow(int card) {
        ++flows;
        mFinishFlag=false;
        dev.qph.swift.DkCalibrationUiTest.show(this,dialog);
    }
    private void qph$dismissDialog() { dialog.dismiss(); }
    public int restarts;
    private boolean videoClosed;
    private void closeVideo(Object video) { assert video!=null; videoClosed=true; }
    private void showCalibrateCard(int card) {
        assert videoClosed && card==1;
        videoClosed=false;
        ++restarts;
    }
    private void finishCalibrate(boolean result,boolean exit) {
        if (mFinishFlag) return;
        mFinishFlag=true;
        ++finishes;
        dev.qph.swift.DkCalibrationUiTest.dismiss(this);
    }
    // tests/run.py restores Kotlin's JVM method name, which contains a hyphen
    // that the Java source language cannot declare.
    private static void showCalibrateDialog$lambda_2(CalibrateManager manager,Object ignored) {
        ++manager.dismissed;
        if (!manager.mFinishFlag) manager.finishCalibrate(false,false);
    }
    public void close() { mFinishFlag=true; }
    public boolean closed() { return mFinishFlag; }
    public int started,cards;
    private static void qph$standStart(Object manager,Object a,Object b,Object c) {
        ++((CalibrateManager)manager).started;
    }
    private void qph$standCard(boolean retry) { ++cards; }
    private static void qph$standResult(Object manager,Object a,Object b,Object c,Object d,Object e) {
        dev.qph.swift.DkCalibrationUiTest.consumed();
    }
    private static void qph$squatResult(Object manager,Object a,Object b,Object c,Object d,Object e) {
        dev.qph.swift.DkCalibrationUiTest.consumed();
    }
    private static void qph$dynamicResult(Object manager,Object a,Object b,Object c,Object d,Object e) {
        dev.qph.swift.DkCalibrationUiTest.consumed();
    }
}
