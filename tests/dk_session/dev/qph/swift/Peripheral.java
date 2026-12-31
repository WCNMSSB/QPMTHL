package dev.qph.swift;

public class Peripheral {
    public Runnable observer;
    public int status = -3, starts, releases;
    public int samples;
    public int[] ids = new int[0];
    public DkPipeline.HeadSource head;
    private DkPipeline.MotionSource source;
    public boolean wear;
    public void motion(DkPipeline.MotionSource src) { source=src; }
    public boolean bodyReady() { return wear && samples==2 && ids.length==2 && status==2; }
    public void locate(long stamp,java.util.function.Consumer<byte[]> result) { source.request(stamp,result); }
    public void solved(byte[] frame) { source.solved(frame); }
    public void heads(DkPipeline.HeadSource source) { head=source; }
    public void requestHead(long time,java.util.function.Consumer<byte[]> result) { head.request(time,result); }
    public int[] streamIds() { return ids.clone(); }
    public int streamSamples() { return samples; }
    public int streamState() { return status; }
    public void stream(Runnable callback) {
        observer = callback;
        if (callback != null) {
            ++starts;
            callback.run();
        } else ++releases;
    }
}
