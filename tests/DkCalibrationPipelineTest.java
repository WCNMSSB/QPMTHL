package dev.qph.swift;

import java.io.*;
import java.nio.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Protocol/lifecycle tests. Optional arguments select the real local ARM64
 * worker and stock algorithm; all sensor/head inputs here are synthetic.
 */
public final class DkCalibrationPipelineTest {
    private static final long TIME=9500000000L;
    private final LinkedBlockingQueue<String> events=new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<Integer> frames=new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<DkPipeline.Result> results=new LinkedBlockingQueue<>();
    private final DkPipeline input;
    private final String[] args;
    private boolean badReply;
    private final CountDownLatch secondAck=new CountDownLatch(1);
    private final CountDownLatch releaseAck=new CountDownLatch(1);
    private volatile boolean holdAck;

    DkCalibrationPipelineTest(String[] arguments) {
        args=arguments;
        input=new DkPipeline(this::launch,()->TIME,events::add);
    }
    private static <T> T take(LinkedBlockingQueue<T> queue) throws Exception {
        T result=queue.poll(35,TimeUnit.SECONDS);
        if (result==null) throw new AssertionError("missing response");
        return result;
    }
    private void event(String expected) throws Exception { assert expected.equals(take(events)); }
    private void result(int mask) throws Exception {
        DkPipeline.Result result=take(results);
        assert result.mask==mask && !result.calibrated && result.firstRole==-1 && result.secondRole==-1;
    }
    private void samples(int active,int expected) {
        for (int stage=-1;stage<=6;++stage) {
            int count=input.calibrationSamples(stage);
            assert count==(stage==active ? expected : -1) : "stage "+stage+" count "+count;
        }
    }
    private static byte[] head(long time,long epoch) {
        ByteBuffer out=ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN);
        out.putLong(epoch).putLong(time);
        for (double value:new double[]{0,1.72,0,0,0,0,1}) out.putDouble(value);
        return out.array();
    }
    private static void headChecks() {
        assert DkPipeline.validHead(head(TIME,11),TIME);
        assert !DkPipeline.validHead(null,TIME) && !DkPipeline.validHead(new byte[71],TIME);
        assert !DkPipeline.validHead(head(TIME,0),TIME) && !DkPipeline.validHead(head(TIME,-1),TIME);
        assert !DkPipeline.validHead(head(0,11),0) && !DkPipeline.validHead(head(TIME+1,11),TIME);
        for (int offset=16;offset<72;offset+=8) {
            byte[] data=head(TIME,11);
            ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putDouble(offset,Double.NaN);
            assert !DkPipeline.validHead(data,TIME);
        }
        byte[] data=head(TIME,11);
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putDouble(64,0.75);
        assert !DkPipeline.validHead(data,TIME);
    }
    private void begin() throws Exception {
        double[] parameters=new double[36];
        for (int k=0;k<3;++k) for (int j=0;j<3;++j) parameters[12*k+4*j]=1;
        input.start(1,parameters,2,parameters);
        event("DK input ready");
        assert input.ready() && input.sessionToken()!=null;
        input.stage(1,results::add);
        result(0);
        samples(1,0);
    }
    private void stop(int acceptedA) throws Exception {
        stop(acceptedA,0);
    }
    private void stop(int acceptedA,int acceptedB) throws Exception {
        input.stop();
        assert !input.ready() && input.sessionToken()==null;
        samples(0,-1);
        event("DK input acceptedA="+acceptedA+" acceptedB="+acceptedB+" skipped=0");
        event("DK input released");
        assert results.isEmpty() && frames.isEmpty() && events.isEmpty();
    }
    private void progress(int stage) throws Exception {
        samples(0,-1);
        begin();
        if (stage==2) {
            input.stage(0,results::add);
            result(128);
            input.stage(2,results::add);
            result(0);
            samples(2,0);
        }
        DkImu decoder=new DkImu(1);
        DkImu.Sample first=decoder.accept(DkImuTest.first(),TIME-1000000L);
        DkImu.Sample second=decoder.accept(DkImuTest.second(),TIME);
        DkPipeline.HeadSource valid=(time,reply)->reply.accept(head(time,11));
        input.sample(1,first.arrivalNs,first,valid);
        input.sample(2,first.arrivalNs,first,(time,reply)->reply.accept(head(time-1,11)));
        input.sample(1,TIME,second,valid);
        assert take(frames)==0x51 && take(frames)==0x42 && take(frames)==0x51;
        holdAck=true;
        input.sample(2,TIME,second,valid);
        try {
            assert secondAck.await(2,TimeUnit.SECONDS);
            samples(stage,0); // No second-slot head acknowledged yet.
        } finally { releaseAck.countDown(); }
        assert take(frames)==0x52;
        // A repeated command must preserve the stage's acknowledged count.
        input.stage(stage,results::add);
        result(0);
        samples(stage,1);
        assert !input.calibrated();
        input.stage(0,results::add);
        samples(0,-1);
        result(128);
        input.stage(stage,results::add);
        result(0);
        samples(stage,0);
        stop(2,2);
    }
    private void lateAck() throws Exception {
        begin();
        DkImu decoder=new DkImu(1);
        DkImu.Sample first=decoder.accept(DkImuTest.first(),TIME-1000000L);
        DkImu.Sample second=decoder.accept(DkImuTest.second(),TIME);
        DkPipeline.HeadSource valid=(time,reply)->reply.accept(head(time,11));
        input.sample(1,first.arrivalNs,first,valid);
        assert take(frames)==0x51;
        holdAck=true;
        input.sample(2,first.arrivalNs,first,valid);
        try {
            assert secondAck.await(2,TimeUnit.SECONDS);
            input.stage(0,results::add);
            input.stage(2,results::add);
            samples(2,0);
        } finally { releaseAck.countDown(); }
        assert take(frames)==0x52;
        result(128);
        result(0);
        // Slot 2's late standing ACK cannot make one squat sample a pair.
        input.sample(1,TIME,second,valid);
        assert take(frames)==0x51;
        input.stage(2,results::add);
        result(0);
        samples(2,0);
        input.sample(2,TIME,second,valid);
        assert take(frames)==0x52;
        input.stage(2,results::add);
        result(0);
        samples(2,1);
        input.stage(4,results::add);
        result(0);
        samples(0,-1);
        input.stage(3,results::add);
        result(0);
        samples(0,-1);
        stop(2,2);
    }
    private void ordered() throws Exception {
        begin();
        LinkedBlockingQueue<Consumer<byte[]>> lookups=new LinkedBlockingQueue<>();
        input.sample(1,TIME,new DkImu(1).accept(DkImuTest.first(),TIME),
            (time,reply)->{ assert time==TIME; lookups.add(reply); });
        input.stage(0,results::add);
        assert results.isEmpty();
        take(lookups).accept(head(TIME,11));
        assert take(frames)==0x51;
        result(128); // One standing record is insufficient in the real library.
        stop(1);
    }
    private void missing() throws Exception {
        begin();
        input.sample(1,TIME,new DkImu(1).accept(DkImuTest.first(),TIME),(time,reply)->reply.accept(new byte[71]));
        assert take(frames)==0x41;
        input.stage(0,results::add);
        result(128);
        stop(1);
    }
    private void recenter() throws Exception {
        begin();
        DkImu.Sample sample=new DkImu(1).accept(DkImuTest.first(),TIME);
        input.sample(1,TIME,sample,(time,reply)->reply.accept(head(time,11)));
        assert take(frames)==0x51;
        input.sample(2,TIME,sample,(time,reply)->reply.accept(head(time,12)));
        input.stage(0,results::add);
        result(-1);
        DkPipelineTest.failure(events,"head","protocol",false);
        assert !input.ready();
        samples(0,-1);
        input.stop();
        assert results.isEmpty() && frames.isEmpty();
    }
    private void cancelled() throws Exception {
        begin();
        LinkedBlockingQueue<Consumer<byte[]>> lookups=new LinkedBlockingQueue<>();
        input.sample(1,TIME,new DkImu(1).accept(DkImuTest.first(),TIME),(time,reply)->lookups.add(reply));
        input.stage(0,results::add);
        input.stop();
        result(-1);
        take(lookups).accept(head(TIME,11));
        event("DK input acceptedA=0 acceptedB=0 skipped=0");
        event("DK input released");
        assert results.isEmpty() && frames.isEmpty();
    }
    private void invalidReply() throws Exception {
        if (args.length>0) return;
        begin();
        badReply=true;
        input.stage(0,results::add);
        result(-1);
        DkPipelineTest.failure(events,"stage","protocol",false);
        assert !input.ready();
        input.stop();
    }

    private void beforeSession() throws Exception {
        assert !input.ready();
        input.stage(1,results::add);
        result(-1);
        double[] parameters=new double[36];
        for (int k=0;k<3;++k) for (int j=0;j<3;++j) parameters[12*k+4*j]=1;
        input.start(1,parameters,2,parameters);
        event("DK input ready");
        assert input.ready();
        // A recording request rejected before a pair existed must not be
        // inherited by a later pair. Its first sample has no head lookup.
        input.sample(1,TIME,new DkImu(1).accept(DkImuTest.first(),TIME),
            (time,reply)->{ throw new AssertionError("old recording inherited"); });
        assert take(frames)==0x41;
        input.stage(0,results::add);
        result(128);
        stop(1);
    }
    private Process launch() throws IOException {
        Process real=null;
        if (args.length>0) {
            ProcessBuilder launch=new ProcessBuilder(args[0],new File(args[1],"qph-dk-input").getAbsolutePath());
            launch.environment().clear();
            launch.environment().put("LD_LIBRARY_PATH",args[2]);
            launch.directory(new File(args[1]));
            launch.redirectError(new File("/dev/null"));
            real=launch.start();
        }
        return new Child(real);
    }
    final class Child extends Process {
        final Process real;
        final LinkedBlockingQueue<Integer> replies=new LinkedBlockingQueue<>();
        final ByteArrayOutputStream packet=new ByteArrayOutputStream();
        volatile boolean ended;
        Child(Process process) { real=process; }
        void reply(int value) { replies.add(value); }
        public OutputStream getOutputStream() {
            return new OutputStream() {
                public void write(int value) throws IOException {
                    packet.write(value);
                    if (real!=null) real.getOutputStream().write(value);
                }
                public void flush() throws IOException {
                    if (real!=null) real.getOutputStream().flush();
                    byte[] bytes=packet.toByteArray(); packet.reset();
                    int tag=bytes[0]&255;
                    if (bytes.length==580) { assert tag=='Q' && bytes[3]=='2'; reply(0x70); }
                    else if (tag==0x20) {
                        assert bytes.length==2;
                        int next=bytes[1],mask=next==0?128:0;
                        ByteBuffer out=ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN);
                        out.put((byte)0x60).putInt(badReply?0:mask).put((byte)(next>=4?0:next));
                        out.put((byte)(badReply?1:0)).putInt(badReply?7:-1).putInt(badReply?7:-1);
                        for (byte b:out.array()) reply(b&255);
                    } else if (tag==0) { assert bytes.length==1; reply(0x7e); }
                    else {
                        assert (tag==1 || tag==2) && bytes.length==97 || (tag==17 || tag==18) && bytes.length==161;
                        reply(0x40+tag);
                    }
                }
            };
        }
        public InputStream getInputStream() {
            return new InputStream() {
                public int read() throws IOException {
                    int expected;
                    try { expected=replies.poll(5,TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { throw new IOException(); }
                    int value=real==null?expected:real.getInputStream().read();
                    if (holdAck && value==0x52) {
                        secondAck.countDown();
                        try { if (!releaseAck.await(2,TimeUnit.SECONDS)) throw new IOException(); }
                        catch (InterruptedException interrupted) { throw new IOException(); }
                    }
                    // The synthetic child only predicts stage error masks;
                    // real library payload bytes are consumed unchanged.
                    if (value==0x41 || value==0x42 || value==0x51 || value==0x52) frames.add(value);
                    if (value==0x7e) ended=true;
                    return value;
                }
            };
        }
        public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        public void destroy() { destroyForcibly(); }
        public Process destroyForcibly() { ended=true; if (real!=null) real.destroyForcibly(); return this; }
        public int waitFor() throws InterruptedException { return real==null?0:real.waitFor(); }
        public boolean waitFor(long time,TimeUnit unit) throws InterruptedException { return real==null?ended:real.waitFor(time,unit); }
        public int exitValue() { if (real!=null) return real.exitValue(); if (!ended) throw new IllegalThreadStateException(); return 0; }
    }
    public static void main(String[] args) throws Exception {
        headChecks();
        new DkCalibrationPipelineTest(args).progress(1);
        new DkCalibrationPipelineTest(args).progress(2);
        new DkCalibrationPipelineTest(args).lateAck();
        new DkCalibrationPipelineTest(args).ordered();
        new DkCalibrationPipelineTest(args).beforeSession();
        new DkCalibrationPipelineTest(args).missing();
        new DkCalibrationPipelineTest(args).recenter();
        new DkCalibrationPipelineTest(args).cancelled();
        new DkCalibrationPipelineTest(args).invalidReply();
        System.out.println("PASS DK calibration pipe: head validation, per-stage two-slot ACK counts, ordered head lookup, actual negative stage result, missing head, recenter, cancellation and malformed reply; "+
            (args.length==0?"test substitute":"Android ARM64 and stock algorithm"));
    }
}
