package dev.qph.swift;

import android.bluetooth.BluetoothDevice;
import android.os.Handler;
import android.os.SystemClock;
import java.io.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Production Peripheral, GATT and input owner, with simulated radio and child. */
public final class DkPeripheralInputTest {
    private final LinkedBlockingQueue<String> events=new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<Integer> acks=new LinkedBlockingQueue<>();
    // Do not let the fake worker acknowledge initialization in the middle
    // of the second GATT sample callback. Explicitly release it from event().
    private final java.util.concurrent.Semaphore init=new java.util.concurrent.Semaphore(0);
    private final AtomicInteger starts=new AtomicInteger();
    private final DkPipeline pipe=new DkPipeline(()->{
        starts.incrementAndGet();
        return new Child();
    },SystemClock::elapsedRealtimeNanos,events::add);
    private final DkReconnectTest t=new DkReconnectTest(pipe);

    final class Child extends Process {
        final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        volatile boolean ended;
        public OutputStream getOutputStream() { return sent; }
        public InputStream getInputStream() {
            return new InputStream() {
                public int read() {
                    byte[] bytes=sent.toByteArray();
                    if (bytes.length==580) {
                        try { if (!init.tryAcquire(5,TimeUnit.SECONDS)) throw new AssertionError("init not released"); }
                        catch (InterruptedException ex) { throw new AssertionError(ex); }
                        return 0x70;
                    }
                    if ((bytes.length-580)%97==1) { ended=true;return 0x7e; }
                    int reply=0x40+bytes[bytes.length-97];
                    acks.add(reply);
                    return reply;
                }
            };
        }
        public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        public void destroy() { ended=true; }
        public int waitFor() { return 0; }
        public boolean waitFor(long time,TimeUnit unit) { return ended; }
        public int exitValue() { if (!ended) throw new IllegalThreadStateException();return 0; }
    }

    private void event(String value) throws Exception {
        if ("DK input ready".equals(value)) init.release();
        DkPipelineTest.receive(events,value);
    }
    private void samples(int seq) {
        t.a.gatt.receive(DkReconnectTest.frame(1,seq));
        t.b.gatt.receive(DkReconnectTest.frame(2,seq));
    }
    private void release(int a,int b) throws Exception {
        event("DK input acceptedA="+a+" acceptedB="+b+" skipped=0");
        event("DK input released");
    }
    static byte[] pose(long stamp) {
        return java.nio.ByteBuffer.allocate(72).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putLong(11).putLong(stamp).putDouble(64,1).array();
    }
    private void prepareWindow() throws Exception {
        SystemClock.advance(10000);
        t.app.prefs.put(t.b.getAddress(),2);
        t.p.resume();
        t.ready(t.a,1,true);
        t.ready(t.b,0,true);
        t.request(24,1);
        for (BluetoothDevice unit:new BluetoothDevice[]{t.a,t.b}) {
            unit.gatt.respond(11,0);
            unit.gatt.respond(2,1);
        }
        samples(1);
        event("DK input ready");
        java.util.ArrayList<Boolean> results=new java.util.ArrayList<>();
        t.p.prepareCalibration(null,results::add);
        assert results.equals(java.util.Collections.singletonList(false));
        assert t.p.calibrationProblem().contains("头显");
        results.clear();
        t.p.heads((stamp,reply)->reply.accept(pose(stamp+1)));
        t.p.prepareCalibration(null,results::add);
        assert results.isEmpty();
        t.p.heads((stamp,reply)->reply.accept(pose(stamp)));
        Handler.fireTimer(125);
        assert results.equals(java.util.Collections.singletonList(true));
        Object ticket=t.p.calibrationToken();
        assert t.p.calibrationCurrent(ticket);
        t.p.heads(null);
        assert !t.p.calibrationCurrent(ticket);

        DkWindowHead.supported=true;
        t.p.prepareCalibration(null,results::add);
        Object local=t.p.calibrationToken();
        assert results.equals(java.util.Arrays.asList(true,true)) && t.p.calibrationCurrent(local);
        t.p.heads((stamp,reply)->reply.accept(null));
        t.p.stream(()->{});
        t.p.heads(null);
        // The VR client masks the latency transition. Expiry must still stop
        // the local XR session without interrupting a live VR input stream.
        Handler.fireTimer(120000);
        assert !t.p.calibrationCurrent(local) && DkWindowHead.latest.failed();
        assert t.p.streamState()==2 && t.p.streamSamples()==2;
        t.p.prepareCalibration(null,results::add);
        local=t.p.calibrationToken();
        t.p.stream(null);
        assert t.p.calibrationCurrent(local) && starts.get()==1;
        t.b.gatt.drop(8);
        assert !t.p.calibrationCurrent(local) && DkWindowHead.latest.failed();
        release(0,0);
        t.a.gatt.respond(11,7);
        t.a.gatt.respond(2,1);
        Handler.fireTimer(1500);
        t.ready(t.b,0,true);
        t.request(24,1);
        for (BluetoothDevice unit:new BluetoothDevice[]{t.a,t.b}) {
            unit.gatt.respond(11,0);
            unit.gatt.respond(2,1);
        }
        SystemClock.advance(1);
        samples(2);
        event("DK input ready");
        t.p.prepareCalibration(null,results::add);
        local=t.p.calibrationToken();
        assert t.p.calibrationCurrent(local) && starts.get()==2;
        t.p.stopped();
        assert !t.p.calibrationCurrent(local) && DkWindowHead.latest.failed();
        release(0,0);
        t.turnOff();
    }
    private void test() throws Exception {
        SystemClock.advance(10000);
        t.app.prefs.put(t.b.getAddress(),2);
        t.p.resume();
        t.ready(t.a,1,true);
        assert java.util.Arrays.equals(t.p.streamIds(),new int[]{1});
        t.ready(t.b,0,true);
        assert java.util.Arrays.equals(t.p.streamIds(),new int[]{1,2});
        samples(1);
        assert starts.get()==0;
        t.p.stream(()->{});
        t.a.gatt.respond(11,0);
        t.a.gatt.respond(2,1);
        samples(2);
        assert starts.get()==0;
        t.b.gatt.respond(11,0);
        t.b.gatt.respond(2,1);
        // An invalid block never creates a process, even with both fast modes confirmed.
        t.p.calibration(t.b,new byte[144]);
        samples(3);
        assert starts.get()==0;
        java.util.ArrayList<Boolean> results=new java.util.ArrayList<>();
        t.p.prepareCalibration(null,results::add);
        assert results.equals(java.util.Collections.singletonList(false));
        assert t.p.calibrationProblem().contains("出厂参数") && starts.get()==0;
        t.p.finishCalibration(false);
        byte[] factory=new byte[144];
        java.nio.ByteBuffer f=java.nio.ByteBuffer.wrap(factory).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int j=0;j<3;j++) for(int k=0;k<3;k++) f.putFloat((12*j+4*k)*4,1);
        t.p.calibration(t.b,factory);
        SystemClock.advance(500);
        Handler.fireTimer(500);
        samples(4);
        event("DK input ready");
        SystemClock.advance(1);
        samples(5);
        DkPipelineTest.receive(acks,0x41);
        DkPipelineTest.receive(acks,0x42);
        t.b.gatt.drop(8);
        assert java.util.Arrays.equals(t.p.streamIds(),new int[]{1});
        release(1,1);
        t.a.gatt.respond(11,7);
        t.a.gatt.respond(2,1);
        Handler.fireTimer(1500);
        t.ready(t.b,0,true);
        for(BluetoothDevice unit:new BluetoothDevice[]{t.a,t.b}) {
            unit.gatt.respond(11,0);
            unit.gatt.respond(2,1);
        }
        // A new process uses the new connection's lower sensor counter.
        SystemClock.advance(1);
        t.a.gatt.receive(DkReconnectTest.frame(1,6));
        t.b.gatt.receive(DkReconnectTest.frame(2,1));
        event("DK input ready");
        assert starts.get()==2;
        SystemClock.advance(500);
        Handler.fireTimer(500);
        release(0,0);
        assert t.p.streamState()==2 && t.p.streamSamples()==0;
        SystemClock.advance(1);
        t.a.gatt.receive(DkReconnectTest.frame(1,7));
        t.b.gatt.receive(DkReconnectTest.frame(2,2));
        event("DK input ready");
        t.p.stream(null);
        release(0,0);
        t.turnOff();
        assert starts.get()==3 && acks.isEmpty() && events.isEmpty();
    }
    public static void main(String[] args) throws Exception {
        new DkPeripheralInputTest().test();
        new DkPeripheralInputTest().prepareWindow();
        System.out.println("PASS DK window: require timestamped pose, retry, invalidate remote, preserve local capture on VR release");
        System.out.println("PASS DK input gating, invalid parameters, GATT loss, reconnect, expiry and VR release");
    }

}

// Replace only the local XR runtime. Android ARM64 tests exercise the real JNI
// with tracked/untracked locations and event loss separately.
final class DkWindowHead implements DkPipeline.HeadSource {
    static boolean supported;
    static DkWindowHead latest;
    boolean ended;
    static DkWindowHead open(android.app.Activity host) {
        latest=new DkWindowHead();
        latest.ended=!supported;
        return latest;
    }
    boolean failed() { return ended; }
    void close() { ended=true; }
    public void request(long stamp,java.util.function.Consumer<byte[]> reply) {
        reply.accept(ended?null:DkPeripheralInputTest.pose(stamp));
    }
}
