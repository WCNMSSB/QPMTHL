package dev.qph.swift;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;

/** Host exercise of the real Java owner. An optional Android linker,
 * runtime tree and LD path select the locally built native child. */
public final class DkPipelineTest {
    private static final long TIME=9500000000L;
    private final LinkedBlockingQueue<String> events=new LinkedBlockingQueue<>();
    private final AtomicLong now=new AtomicLong(TIME);
    private final AtomicInteger starts=new AtomicInteger();
    private final DkPipeline input;
    private final double[] a=new double[36], b=new double[36];
    private final LinkedBlockingQueue<Integer> ack=new LinkedBlockingQueue<>();
    private volatile boolean holdFrame;
    private final CountDownLatch releaseFrame=new CountDownLatch(1);
    private final CountDownLatch blocked=new CountDownLatch(1);
    private volatile Child latest;
    private volatile boolean stallReady, stallAck, wrongAck;
    private int earlyExit=-1;
    private final CountDownLatch waiting = new CountDownLatch(1);
    private final String[] args;

    DkPipelineTest(String[] argv) {
        args=argv;
        input=new DkPipeline(this::create,now::get,events::add);
        for (int j=0;j<3;j++) for(int k=0;k<3;k++) a[12*j+4*k]=b[12*j+4*k]=1;
        b[9]=0.00001f;
    }

    private Process create() throws IOException {
        starts.incrementAndGet();
        if (args.length>0) {
            File root=new File(args[1]);
            try (InputStream manifest=new FileInputStream(args[3])) { DkRuntime.verify(root,manifest); }
            ProcessBuilder exec=new ProcessBuilder(args[0],new File(root,"qph-dk-input").getAbsolutePath());
            exec.environment().clear();
            exec.environment().put("LD_LIBRARY_PATH",args[2]);
            exec.directory(root);
            exec.redirectError(new File("/dev/null"));
            return latest=new Child(exec.start());
        }
        return latest=new Child(null);
    }

    // Observes completed reads so tests never depend on scheduling sleeps.
    final class Child extends Process {
        final Process real;
        final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        final boolean stall=stallReady;
        final CountDownLatch killed=new CountDownLatch(1);
        volatile boolean ended;
        Child(Process process) { real=process; if (earlyExit>=0) ended=true; }
        public OutputStream getOutputStream() {
            return new OutputStream() {
                public void write(int b) throws IOException {
                    sent.write(b);
                    if (real!=null) real.getOutputStream().write(b);
                }
                public void flush() throws IOException {
                    if (real!=null) real.getOutputStream().flush();
                }
                public void close() throws IOException {
                    if (real!=null) real.getOutputStream().close();
                }
            };
        }
        public InputStream getInputStream() {
            return new InputStream() {
                public int read() throws IOException {
                    if (earlyExit>=0) return -1;
                    byte[] data=sent.toByteArray();
                    int tag=data.length==580?0x70:
                        (data.length-580)%97==1?0x7e:0x40+data[data.length-97];
                    if ((stall && tag==0x70) || (stallAck && tag==0x41)) {
                        waiting.countDown();
                        try {
                            if (!killed.await(5,TimeUnit.SECONDS)) throw new AssertionError("child survived deadline");
                        } catch (InterruptedException interrupted) { throw new IOException(); }
                        throw new IOException();
                    }
                    if (holdFrame && tag==0x41) {
                        blocked.countDown();
                        try {
                            if (!releaseFrame.await(2,TimeUnit.SECONDS)) throw new IOException();
                        } catch (InterruptedException interrupted) { throw new IOException(); }
                    }
                    int result=real!=null?real.getInputStream().read():tag;
                    if (wrongAck && tag==0x41) result=0x42;
                    if (result==0x7e) ended=true;
                    if (result==0x41 || result==0x42) ack.add(result);
                    return result;
                }
                public void close() throws IOException { if (real!=null) real.getInputStream().close(); }
            };
        }
        public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        public void destroy() { destroyForcibly(); }
        public Process destroyForcibly() {
            ended=true;
            if (real!=null) real.destroyForcibly();
            killed.countDown();
            return this;
        }
        public int waitFor() throws InterruptedException { return real==null?0:real.waitFor(); }
        public boolean waitFor(long time,TimeUnit unit) throws InterruptedException {
            return real==null?ended:real.waitFor(time,unit);
        }
        public int exitValue() {
            if (real!=null) return real.exitValue();
            if (!ended) throw new IllegalThreadStateException();
            return earlyExit>=0?earlyExit:0;
        }
    }

    static void receive(LinkedBlockingQueue<?> queue,Object expected) throws Exception {
        Object actual=queue.poll(35,TimeUnit.SECONDS);
        if (!expected.equals(actual)) throw new AssertionError(expected+" vs "+actual);
    }

    static String failure(LinkedBlockingQueue<String> queue,String operation,String reason,boolean deadline) throws Exception {
        String actual=queue.poll(35,TimeUnit.SECONDS);
        String prefix="DK input unavailable operation="+operation+" reason="+reason+" exit=";
        assert actual!=null && actual.startsWith(prefix) && actual.endsWith(" deadline="+deadline) : actual;
        assert !actual.contains("do not log details") : actual;
        return actual;
    }

    private void begin() throws Exception {
        assert !input.ready();
        assert input.sessionToken()==null;
        input.start(0,a,2,b);
        input.start(2,a,2,b);
        input.start(1,null,2,b);
        input.start(1,a,2,new double[36]);
        assert starts.get()==0;
        assert !input.ready();
        input.start(1,a,2,b);
        receive(events,"DK input ready");
        assert input.ready();
        Object session=input.sessionToken();
        assert session!=null;
        input.start(1,a,2,b);
        assert starts.get()==1 && input.sessionToken()==session;
    }
    private void normal() throws Exception {
        begin();
        DkImu d=new DkImu(1);
        DkImu.Sample s=d.accept(DkImuTest.first(),TIME);
        DkImu.Sample next=d.accept(DkImuTest.second(),TIME+1000000L);
        input.sample(3,TIME,s);
        input.sample(1,TIME,s);
        receive(ack,0x41);
        input.sample(1,TIME,s);
        input.sample(2,TIME,s);
        receive(ack,0x42);
        now.set(TIME+1000000L);
        input.sample(1,TIME+1000000L,next);
        receive(ack,0x41);
        long stale=TIME+105000000L;
        now.set(stale);
        input.sample(2,TIME+1000000L,next);
        // A valid fresh sample following a stale one acts as an ordering barrier.
        DkImu.Sample valid=d.accept(DkImuTest.fromHex(
                "ccd30b00e8030080ff7fffff0000000840cc00000080ffff010d7a"),stale);
        input.sample(2,stale,valid);
        receive(ack,0x42);
        input.stop();
        assert !input.ready() && input.sessionToken()==null;
        receive(events,"DK input acceptedA=2 acceptedB=2 skipped=2");
        receive(events,"DK input released");
        byte[] sent=latest.sent.toByteArray();
        assert sent.length==580+4*97+1 && sent[sent.length-1]==0;
        ByteBuffer in=ByteBuffer.wrap(sent).order(ByteOrder.LITTLE_ENDIAN);
        assert in.getInt()==0x324b4451;
        for(double[] params:new double[][]{a,b}) for(double v:params) assert in.getDouble()==v;
        assert in.get()==1 && in.getLong()==TIME && in.getLong()==s.sensorNs;
        assert ack.isEmpty() && events.isEmpty();
        input.sample(1,TIME,s);
        input.stop();
        assert starts.get()==1;
    }

    private void replace() throws Exception {
        begin();
        Object prior=input.sessionToken();
        holdFrame=true;
        DkImu.Sample frame=new DkImu(1).accept(DkImuTest.first(),TIME);
        input.sample(1,TIME,frame);
        assert blocked.await(2,TimeUnit.SECONDS);
        input.sample(2,TIME,frame);
        input.stop();
        assert !input.ready();
        input.start(1,a,3,b);
        assert !input.ready();
        input.stop();
        input.start(2,b,1,a);
        assert !input.ready();
        assert starts.get()==1;
        holdFrame=false;
        releaseFrame.countDown();
        receive(events,"DK input acceptedA=1 acceptedB=0 skipped=0");
        receive(events,"DK input released");
        receive(events,"DK input ready");
        assert input.ready() && input.sessionToken()!=prior;
        assert starts.get()==2;
        input.stop();
        receive(events,"DK input acceptedA=0 acceptedB=0 skipped=0");
        receive(events,"DK input released");
    }

    private void failure() throws Exception {
        DkPipeline bad=new DkPipeline(()->{
            starts.incrementAndGet();
            throw new IOException("do not log details");
        },now::get,events::add);
        bad.start(1,a,2,b);
        assert failure(events,"launch","io",false).contains(" exit=none ");
        assert !bad.ready() && bad.sessionToken()==null;
        bad.start(1,a,2,b);
        bad.stop();
        assert starts.get()==1 && events.isEmpty();
    }

    private void exitedAtStart() throws Exception {
        if (args.length>0) return;
        earlyExit=7;
        input.start(1,a,2,b);
        assert failure(events,"initialize","protocol",false).contains(" exit=7 ");
        assert !input.ready() && input.sessionToken()==null;
        input.stop();
    }

    private void cancelledStart() throws Exception {
        stallReady=true;
        input.start(1,a,2,b);
        assert waiting.await(5,TimeUnit.SECONDS);
        assert !input.ready() && input.sessionToken()==null;
        Child old=latest;
        input.stop();
        assert !input.ready();
        stallReady=false;
        input.start(2,b,1,a);
        failure(events,"initialize","io",true);
        receive(events,"DK input ready");
        assert input.ready();
        assert old.killed.getCount()==0 && starts.get()==2;
        input.stop();
        receive(events,"DK input acceptedA=0 acceptedB=0 skipped=0");
        receive(events,"DK input released");
    }

    private void brokenFrame(boolean stall) throws Exception {
        begin();
        Object prior=input.sessionToken();
        stallAck=stall;
        wrongAck=!stall;
        Child old=latest;
        input.sample(1,TIME,new DkImu(1).accept(DkImuTest.first(),TIME));
        if (stall) assert waiting.await(5,TimeUnit.SECONDS);
        failure(events,"frame",stall?"io":"protocol",stall);
        assert !input.ready() && input.sessionToken()==null;
        if (args.length==0 || stall) assert old.killed.await(2,TimeUnit.SECONDS);
        else assert old.waitFor(2,TimeUnit.SECONDS) && !old.isAlive();
        // A failed pair stays disabled until its owner invalidates it.
        input.start(1,a,2,b);
        assert starts.get()==1;
        input.stop();
        stallAck=wrongAck=false;
        input.start(1,a,2,b);
        receive(events,"DK input ready");
        assert starts.get()==2 && input.sessionToken()!=null && input.sessionToken()!=prior;
        input.stop();
        receive(events,"DK input acceptedA=0 acceptedB=0 skipped=0");
        receive(events,"DK input released");
    }

    private void manifest() throws Exception {
        ProcessBuilder launch=DkRuntime.command();
        String home="/system/app/QPHTracker/dk";
        assert launch.command().equals(java.util.Collections.singletonList(home+"/qph-dk-input"));
        assert launch.directory().equals(new File(home));
        assert launch.environment().equals(java.util.Collections.singletonMap("LD_LIBRARY_PATH",
                home+"/libs:/apex/com.android.i18n/lib64:/system_ext/lib64:/apex/com.android.art/lib64"));
        assert launch.redirectError().file().equals(new File("/dev/null"));
        if (args.length==0) return;
        File root=new File(args[1]);
        byte[] rows=Files.readAllBytes(Paths.get(args[3]));
        DkRuntime.verify(root,new ByteArrayInputStream(rows));
        String all=new String(rows,"US-ASCII");
        for (String invalid:new String[]{all.substring(1),all+all,all.replace("libs/","../"),
                all.replace("qph-dk-input","qph-odd"),all.substring(all.indexOf('\n')+1),
                (all.startsWith("5")?"a":"5")+all.substring(1)}) {
            try {
                DkRuntime.verify(root,new ByteArrayInputStream(invalid.getBytes("US-ASCII")));
                throw new AssertionError("invalid manifest accepted");
            } catch(IOException expected) {}
        }
    }

    static void pairing() {
        final long ms=1000000;
        DkPipeline.ObservationBudget budget=new DkPipeline.ObservationBudget();
        assert budget.allowed(ms);
        budget.finished(ms,40*ms);
        assert budget.allowed(41*ms);
        budget.finished(50*ms,90*ms);
        assert !budget.allowed(589*ms);
        budget.finished(300*ms,310*ms);
        assert !budget.allowed(589*ms) && budget.allowed(590*ms);
        budget.finished(600*ms,854*ms);
        assert !budget.allowed(1353*ms) && budget.allowed(1354*ms);
        DkPipeline.Pairing p=new DkPipeline.Pairing();
        for (int a=0;a<2;a++) {
            p.clear();
            int b=1-a;
            assert p.offer(b,13*ms)==0 && p.waiting();
            assert p.offer(a,100*ms)==0 && p.waiting();
            assert p.offer(b,113*ms)==113*ms && !p.waiting();
            assert p.offer(a,200*ms)==0 && p.waiting();
            assert p.offer(b,213*ms)==213*ms && !p.waiting();
            assert p.observationDelay(100*ms)==50*ms;
            assert p.observationDelay(200*ms)==0;
            // A retransmission cannot match the next leg, nor can a pair
            // consumed while busy reappear on the following cycle.
            assert p.offer(b,213*ms)==0 && !p.waiting();
            assert p.offer(a,300*ms)==0 && p.offer(a,400*ms)==0;
            assert p.offer(b,413*ms)==413*ms && p.observationDelay(100*ms)==0;
            assert p.offer(a,500*ms)==0 && p.offer(b,550*ms)==550*ms;
            assert p.offer(a,600*ms)==0 && p.offer(b,650*ms)==650*ms;
            assert p.observationDelay(100*ms)==44*ms;
            p.clear();
            assert !p.waiting() && p.offer(a,200*ms)==0 && p.offer(b,202*ms)==202*ms;
            for (int t=225;t<=300;t+=25) {
                assert p.offer(a,t*ms)==0;
                assert p.offer(b,(t+2)*ms)==(t+2)*ms;
                assert p.observationDelay(100*ms)==0;
            }
            assert p.offer(a,325*ms)==0;
            p.clear();
            assert !p.waiting() && p.offer(b,327*ms)==0;
        }
        System.out.println("PASS DK two-link phase alignment, late and missing notifications, one-shot consumption");
    }

    public static void main(String[] args) throws Exception {
        pairing();
        if (args.length!=0 && args.length!=4) throw new IllegalArgumentException();
        new DkPipelineTest(args).manifest();
        new DkPipelineTest(args).normal();
        new DkPipelineTest(args).replace();
        new DkPipelineTest(args).failure();
        new DkPipelineTest(args).exitedAtStart();
        new DkPipelineTest(args).cancelledStart();
        new DkPipelineTest(args).brokenFrame(false);
        new DkPipelineTest(args).brokenFrame(true);
        System.out.println("PASS DK input owner, real byte layout, acknowledgement, age, teardown, "+
                "readiness, restart, startup exit diagnostics, failure and deadlines, "+(args.length==0?"simulated child":"verified Android ARM64 worker"));
    }
}
