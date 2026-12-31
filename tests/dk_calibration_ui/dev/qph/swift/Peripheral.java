package dev.qph.swift;
public final class Peripheral {
    java.util.function.Consumer<DkPipeline.Result> pending;
    int requests;
    java.util.function.Consumer<Boolean> prepared;
    int finishes,preparations,stage,samples;
    int calibrationSamples(int requested) {
        return (requested==1 || requested==2) && requested==stage ? samples : -1;
    }
    void prepareCalibration(android.app.Activity activity,java.util.function.Consumer<Boolean> reply) {
        assert activity!=null;
        ++preparations;
        prepared=reply;
    }
    void finishCalibration(boolean keep) { assert !keep; ++finishes; }
    String calibrationProblem() { return "校准服务尚未就绪，请稍后重试"; }
    Object token=new Object();
    Object calibrationToken() { return token; }
    Object calibrationStageToken() { return token; }
    boolean calibrationCurrent(Object value) { return value==token; }
    void completeCalibration(java.util.function.Consumer<DkPipeline.Result> reply) { pending=reply; ++requests; }
    void reply(int mask,boolean calibrated) {
        java.util.function.Consumer<DkPipeline.Result> target=pending;
        pending=null;
        target.accept(new DkPipeline.Result(mask,calibrated,calibrated?7:-1,calibrated?8:-1));
    }
}
