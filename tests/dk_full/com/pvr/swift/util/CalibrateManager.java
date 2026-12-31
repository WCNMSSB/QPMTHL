package com.pvr.swift.util;

import android.app.*;
import android.view.View;
import java.util.function.BiFunction;

/** Reflection facade only. All methods re-enter the corresponding method of
 * the packaged CalibrateManager, including timers and Binder transactions. */
public final class CalibrateManager {
    private final Activity mContext;
    private final View mCalibrateStand;
    private boolean mFinishFlag;
    public final Dialog dialog=new Dialog();
    public BiFunction<String,Object[],Object> replay;
    public CalibrateManager(Activity host,View stand) {
        mContext=host;
        mCalibrateStand=stand;
    }
    public void finished(boolean value) { mFinishFlag=value; }
    private void call(String name,Object... args) { replay.apply("CalibrateManager."+name,args); }
    private void qph$startFlow(int card) { call("qph$startFlow",this,card); }
    private void qph$dismissDialog() { call("qph$dismissDialog",this); }
    private void qph$standCard(boolean retry) { call("qph$standCard",this,retry); }
    private void showCalibrateCard(int card) { call("showCalibrateCard",this,card); }
    private void closeVideo(Object movie) { call("closeVideo",this,movie); }
    private static void showCalibrateDialog$lambda_2(CalibrateManager m,Object dialog) {
        m.call("showCalibrateDialog$lambda-2",m,dialog);
    }
    private void finishCalibrate(boolean success,boolean exit) { call("finishCalibrate",this,success,exit); }
    private static void qph$standStart(CalibrateManager m,Object a,Object b,Object c) {
        m.call("qph$standStart",m,a,b,c);
    }
    private static void qph$standResult(CalibrateManager m,Object a,Object b,Object c,Object d,Object e) {
        m.call("qph$standResult",m,a,b,c,d,e);
    }
    private static void qph$squatResult(CalibrateManager m,Object a,Object b,Object c,Object d,Object e) {
        m.call("qph$squatResult",m,a,b,c,d,e);
    }
    private static void qph$dynamicResult(CalibrateManager m,Object a,Object b,Object c,Object d,Object e) {
        m.call("qph$dynamicResult",m,a,b,c,d,e);
    }
}
