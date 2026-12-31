package dev.qph.swift;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * One owner on the GATT looper. Only a background thread touches the
 * process, the file system and its pipes. A new pair never inherits a
 * previous process, clock, factory block or queued sample. The two transport
 * slots have no anatomical meaning. No status is a calibration or a pose.
 */
final class DkPipeline {
    interface Launcher {
        Process start() throws IOException;
        default int heightCm() { return 0; }
    }
    interface Monitor { void event(String text); }
    interface HeadSource { void request(long time, Consumer<byte[]> reply); }
    // Request on the GATT owner. Results arrive on the pipe thread and must
    // be checked again on the owner before sending to the current VR client.
    interface MotionSource extends HeadSource {
        void solved(byte[] frame);
        void later(Runnable task,long millis);
    }
    static final int MOTION_BYTES=536, BODY_BYTES=5768;
    static final class Result {
        final int mask;
        final boolean calibrated;
        final int firstRole, secondRole;
        Result(int code, boolean valid, int a, int b) {
            mask=code; calibrated=valid; firstRole=a; secondRole=b;
        }
    }
    private static final Result UNAVAILABLE = new Result(-1,false,-1,-1);

    private static final long MAX_AGE_NS = 100000000L;
    private static final int CAPACITY = 32;
    private static final ScheduledThreadPoolExecutor DEADLINES = deadlines();
    private final Launcher launcher;
    private final LongSupplier now;
    private final Monitor monitor;
    private volatile Session current;
    private final Object lock = new Object();
    private Session pending;
    private boolean running;

    private static ScheduledThreadPoolExecutor deadlines() {
        ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "SwiftDKDeadline");
            thread.setDaemon(true);
            return thread;
        });
        timer.setRemoveOnCancelPolicy(true);
        return timer;
    }

    DkPipeline(Launcher launcher, LongSupplier clock, Monitor monitor) {
        this.launcher = launcher;
        this.now = clock;
        this.monitor = monitor;
    }

    private static ByteBuffer little(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    // Caller must invalidate on link, mode, consent, or owner changes.
    void start(int first, double[] a, int second, double[] b) {
        if (first < 1 || second < 1 || first > DkImu.MAX_ID || second > DkImu.MAX_ID ||
                first == second || a == null || b == null) {
            stop();
            return;
        }
        if (current != null && current.first == first && current.second == second) return;
        stop();
        ByteBuffer header = little(4 + 2 * DkSensorInput.PARAM_BYTES);
        header.put((byte)'Q').put((byte)'D').put((byte)'K').put((byte)'2');
        if (!DkSensorInput.writeFactory(header, a) || !DkSensorInput.writeFactory(header, b)) return;
        current = new Session(first, second, header.array());
        synchronized (lock) {
            pending = current;
            if (!running) {
                running = true;
                try {
                    new Thread(this::run, "SwiftDKInput").start();
                } catch (RuntimeException failure) {
                    running = false;
                    pending = null;
                    current.cancel();
                    unavailable("thread","runtime",null,null);
                }
            }
        }
    }

    void stop() {
        Session s = current;
        current = null;
        if (s == null) return;
        s.cancel();
        synchronized (lock) {
            if (pending == s) {
                pending = null;
                Arrays.fill(s.header,(byte)0);
            }
        }
    }
    boolean failed() { Session s=current; return s!=null && s.cancelled; }
    // The UI may start a stock countdown only after this handshake. Do not
    // retain a stage before a session exists, because a later pair must never
    // inherit a recording request from the previous connection.
    boolean ready() { return sessionToken()!=null; }
    String startupStage() {
        Session s=current;
        return s==null ? "idle" : s.startup;
    }
    // Identity only, for rejecting a result after the same devices acquire a
    // fresh input process. Never expose a token before its native handshake.
    Object sessionToken() {
        Session s=current;
        return s!=null && s.ready && !s.cancelled ? s : null;
    }
    boolean calibrated() { Session s=current; return s!=null && s.ready && !s.cancelled && s.calibrated; }

    // A frame ACK confirms delivery with a head pose. Only the native stage
    // result says whether the vendor accepted enough records for calibration.
    int calibrationSamples(int stage) {
        Session s=current;
        StageCount counter=s==null?null:s.counter;
        if (counter==null || counter.stage!=stage) return -1;
        int count=counter.minimum;
        return s.ready && !s.cancelled && s.counter==counter && current==s ? count : -1;
    }

    void sample(int id, long fitted, DkImu.Sample sample) {
        sample(id,fitted,sample,null);
    }

    void sample(int id, long fitted, DkImu.Sample sample, HeadSource source) {
        sample(id,fitted,sample,source,null);
    }

    // Owner thread only. Notification phases need not match. If calibration
    // ends between A and B, the next A can be much closer to the *following*
    // B. Never compare the two devices' unrelated raw counters or sequence IDs.
    static final class Pairing {
        private final long[] latest=new long[2], period=new long[2], pending=new long[2];
        private long skew;
        void clear() {
            latest[0]=latest[1]=pending[0]=pending[1]=period[0]=period[1]=skew=0;
        }
        boolean waiting() { return pending[0]!=0 || pending[1]!=0; }
        long offer(int slot,long stamp) {
            if (stamp<=latest[slot]) return 0;
            long delta=stamp-latest[slot];
            period[slot]=latest[slot]!=0 && delta<=125000000L ? delta : 0;
            pending[slot]=latest[slot]=stamp;
            if (pending[0]==0 || pending[1]==0) return 0;
            int old=pending[0]<pending[1]?0:1;
            long time=pending[1-old];
            skew=time-pending[old];
            long interval=Math.max(period[0],period[1]);
            long limit=interval==0 ? 65000000L : Math.max(12000000L,interval*3/5);
            pending[old]=0;
            if (skew>limit) return 0;
            pending[1-old]=0;
            return time;
        }
        long observationDelay(long gap) {
            long shortest=Math.min(period[0],period[1]);
            if (shortest<65000000L || gap<65000000L || gap>125000000L) return 0;
            // Leave enough time before the earlier leg's next notification.
            long middle=Math.min(gap/2,shortest-skew-6000000L);
            return middle>=30000000L ? middle : 0;
        }
    }

    void sample(int id, long fitted, DkImu.Sample sample, HeadSource source, MotionSource motion) {
        Session s = current;
        if (s == null || !s.ready || s.cancelled || sample == null) return;
        int index = id == s.first ? 0 : id == s.second ? 1 : -1;
        if (index < 0) return;
        ByteBuffer bytes = little(1 + DkSensorInput.FRAME_BYTES);
        bytes.put((byte)(index + 1));
        if (!s.writer[index].write(bytes, fitted, sample)) { s.discarded.incrementAndGet(); return; }
        Frame frame=new Frame(sample.arrivalNs,bytes.array());
        if (s.recording && source!=null) {
            frame.head=new CompletableFuture<>();
            try { source.request(fitted,head -> frame.head.complete(head==null?null:head.clone())); }
            catch (RuntimeException failure) { frame.head.complete(null); }
        }
        if (!s.queue.offer(frame)) { s.discarded.incrementAndGet(); return; }
        if (motion==null || !s.calibrated || s.recording) {
            s.resetPair();
            s.source=null;
            return;
        }
        if (s.source!=motion) {
            s.source=motion;
            s.resetPair();
        }
        long stamp=s.pair.offer(index,fitted);
        if (stamp==0) return;
        long gap=stamp-s.lastBody;
        // Both IMU records still go to the vendor. If a complete pair arrived
        // while it was busy, never combine half of it with the next pair.
        // SW097 reports pairs 12.5 ms apart at latency 0. A 16 ms floor
        // discards every other pair even when the worker is already idle.
        // Keep a hard burst limit and never queue a second solve.
        if (gap<10000000L || !s.solving.compareAndSet(false,true)) {
            s.busy.incrementAndGet();
            return;
        }
        s.lastBody=stamp;
        Motion job=new Motion(sample.arrivalNs,stamp,motion,s.capture,false);
        if (!s.queue.offer(job)) { s.solving.set(false); return; }
        try { motion.request(stamp,job.head::complete); }
        catch (RuntimeException unavailable) { job.head.complete(null); }
        // At 10-11 Hz the DK hand IK can lose a controller during a normal
        // opposing head/hand movement. Sample real XR history once between
        // slow pairs. Never replay IMUs or return this internal update to VR.
        long extra=s.pair.observationDelay(gap);
        if (extra>0 && s.observation.allowed(stamp)) {
            long middle=stamp+extra;
            long delay=middle-now.getAsLong();
            if (delay>0 && delay<=65000000L)
                motion.later(()->observeHands(s,job,middle),(delay+999999)/1000000);
        }
    }

    private void observeHands(Session s,Motion last,long stamp) {
        if (s!=current || s.cancelled || !s.ready || s.recording || !s.calibrated ||
                s.source!=last.source || s.capture!=last.capture || last.stamp!=s.lastBody ||
                s.pair.waiting() || s.solving.get() || !s.queue.isEmpty() ||
                !s.observation.allowed(stamp)) return;
        long t=now.getAsLong();
        if (t<stamp || t-stamp>15000000L) return;
        Motion update=new Motion(t,stamp,last.source,last.capture,true);
        if (!s.queue.offer(update)) return;
        try { last.source.request(stamp,update.head::complete); }
        catch (RuntimeException unavailable) { update.head.complete(null); }
    }

    // Nonblocking on the UI/GATT owner. Commands share the frame queue, so a
    // stop step cannot overtake a head lookup for an earlier sensor sample.
    void stage(int next, Consumer<Result> reply) {
        Session s=current;
        if (next<0 || next>5 || s==null || s.cancelled) {
            if (reply!=null) reply.accept(UNAVAILABLE);
            return;
        }
        // Retire the old counter immediately. A late frame ACK on the worker
        // can update only the counter belonging to its own queued stage.
        if (next!=0) {
            s.calibrated=false;
            s.capture=new Object();
            s.resetPair();
        }
        if (next!=1 && next!=2) s.counter=null;
        else if (s.counter==null || s.counter.stage!=next) s.counter=new StageCount(next);
        Command command=new Command(next,reply,s.counter);
        s.commands.add(command);
        if (!s.queue.offer(command)) {
            s.commands.remove(command);
            command.finish(UNAVAILABLE);
            // Missing a stage boundary invalidates the capture, not just the UI.
            stop();
            return;
        }
        s.recording=next>=1 && next<=3;
    }

    private void run() {
        for (;;) {
            Session s;
            synchronized (lock) {
                s = pending;
                pending = null;
                if (s == null) {
                    running = false;
                    return;
                }
            }
            if (!s.cancelled) process(s);
            Arrays.fill(s.header, (byte)0);
        }
    }

    private static class Frame {
        final long when;
        final byte[] bytes;
        CompletableFuture<byte[]> head;
        Frame(long when, byte[] data) { this.when = when; bytes = data; }
    }
    private static final class Motion extends Frame {
        final MotionSource source;
        final Object capture;
        final long stamp;
        final boolean observe;
        Motion(long when,long stamp,MotionSource source,Object capture,boolean observe) {
            super(when,null);
            this.observe=observe;
            this.source=source;
            this.stamp=stamp;
            this.capture=capture;
            head=new CompletableFuture<>();
        }
    }
    private static final class StageCount {
        final int stage;
        StageCount(int stage) { this.stage=stage; }
        private final int[] counts=new int[2]; // worker only
        volatile int minimum;
        void acknowledge(int slot) {
            ++counts[slot];
            minimum=Math.min(counts[0],counts[1]);
        }
    }
    private static final class Command extends Frame {
        final int next;
        final Consumer<Result> reply;
        final StageCount counter;
        final AtomicBoolean finished=new AtomicBoolean();
        Command(int value,Consumer<Result> result,StageCount counter) {
            super(0,new byte[]{0x20,(byte)value}); next=value; reply=result; this.counter=counter;
        }
        void finish(Result result) {
            if (finished.compareAndSet(false,true) && reply!=null) reply.accept(result);
        }
    }

    // An optional XR-only call occupies the same native process as the next
    // pair. Skip it for a short recovery period if either call overran the
    // middle of a 10-11 Hz sensor interval. Never delay ordinary IMU work.
    static final class ObservationBudget {
        private volatile long resume;
        boolean allowed(long stamp) { return stamp>=resume; }
        void finished(long scheduled,long end) {
            if (end-scheduled>=40000000L) resume=end+500000000L;
        }
    }

    private static final Frame END = new Frame(0, new byte[0]);
    private static final class Session {
        final int first, second;
        final byte[] header;
        final DkSensorInput[] writer = {new DkSensorInput(),new DkSensorInput()};
        final ArrayBlockingQueue<Frame> queue = new ArrayBlockingQueue<>(CAPACITY);
        final AtomicInteger discarded = new AtomicInteger();
        final java.util.Set<Command> commands=ConcurrentHashMap.newKeySet();
        volatile boolean cancelled, ready, recording, calibrated;
        volatile String startup="queued";
        volatile StageCount counter;
        long headEpoch;
        volatile Object capture=new Object();
        volatile MotionSource source;
        final Pairing pair=new Pairing();
        final ObservationBudget observation=new ObservationBudget();
        MotionSource solverOwner; // worker thread only
        final AtomicInteger busy=new AtomicInteger();
        int solved, observations, missing, overdue;
        long lastBody;
        void resetPair() {
            pair.clear();
            lastBody=0;
        }
        final AtomicBoolean solving=new AtomicBoolean();
        int phase;
        volatile Guard guard;
        Session(int a, int b, byte[] data) { first = a; second = b; header = data; }
        void cancel() {
            cancelled = true;
            ready = false;
            calibrated=false;
            queue.clear();
            queue.offer(END);
            for (Command command:commands) command.finish(UNAVAILABLE);
            commands.clear();
            Guard active = guard;
            if (active != null) active.stopSoon();
        }
    }

    /** Bound pipe operations independently of the vendor library's alarms.
     * Cancellation only schedules work. The Bluetooth looper never waits
     * for a native process or closes one of its streams.
     */
    private static final class Guard {
        private final Process process;
        private ScheduledFuture<?> future;
        private long serial, stopAt;
        private boolean expired, closed;
        Guard(Process child) { process = child; }

        synchronized void arm(long millis) throws IOException {
            if (expired || closed) throw new IOException();
            schedule(millis);
        }
        synchronized void stopSoon() {
            if (closed || expired || stopAt != 0) return;
            stopAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
            schedule(1500);
        }
        private void schedule(long millis) {
            if (future != null) future.cancel(false);
            long delay = TimeUnit.MILLISECONDS.toNanos(millis);
            if (stopAt != 0) delay = Math.min(delay, Math.max(0, stopAt-System.nanoTime()));
            long ticket = ++serial;
            future = DEADLINES.schedule(() -> {
                synchronized (Guard.this) {
                    if (closed || ticket != serial) return;
                    expired = true;
                }
                process.destroyForcibly();
            }, delay, TimeUnit.NANOSECONDS);
        }
        synchronized void close() {
            closed = true;
            ++serial;
            if (future != null) future.cancel(false);
        }
        synchronized boolean expired() { return expired; }
    }

    private static final class ProtocolFailure extends IOException {
        ProtocolFailure() { super(); }
    }

    private static void expect(InputStream input, int value) throws IOException {
        if (input.read() != value) throw new ProtocolFailure();
    }

    private static byte[] readBlock(InputStream input,int length) throws IOException {
        byte[] bytes=new byte[length];
        int at=0;
        while (at<bytes.length) {
            int n=input.read(bytes,at,bytes.length-at);
            if (n<=0) throw new ProtocolFailure();
            at+=n;
        }
        return bytes;
    }

    private static Result result(InputStream input,int next) throws IOException {
        expect(input,0x60);
        ByteBuffer b=ByteBuffer.wrap(readBlock(input,14)).order(ByteOrder.LITTLE_ENDIAN);
        int mask=b.getInt(), phase=b.get()&255, calibrated=b.get()&255;
        int a=b.getInt(), c=b.getInt();
        if (phase!=(next>=4?0:next) || calibrated>1 ||
                (calibrated==1 && (next!=0 || mask!=0 || (a!=7 && a!=8) || (c!=7 && c!=8) || a==c)) ||
                (calibrated==0 && (a!=-1 || c!=-1))) throw new ProtocolFailure();
        return new Result(mask,calibrated==1,a,c);
    }

    static boolean validHead(byte[] head,long stamp) {
        return checkedEpoch(head,stamp,0)>0;
    }

    // Zero means unusable. A coordinate change during recording is fatal,
    // even if the first pose in the new coordinate system is malformed.
    private static long checkedEpoch(byte[] head,long stamp,long previous) {
        if (head==null || head.length!=72 || stamp<=0) return 0;
        ByteBuffer h=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        long epoch=h.getLong();
        if (epoch<=0 || h.getLong()!=stamp) return 0;
        if (previous!=0 && previous!=epoch) return -1;
        double norm=0;
        for (int n=0;n<7;++n) {
            double v=h.getDouble();
            if (!Double.isFinite(v)) return 0;
            if (n>=3) norm+=v*v;
        }
        return norm>0.999 && norm<1.001 ? epoch : 0;
    }

    private byte[] withHead(Session s,Frame frame) throws InterruptedException,IOException {
        if (frame.head==null) return frame.bytes;
        byte[] head=null;
        try { head=frame.head.get(50,TimeUnit.MILLISECONDS); }
        catch (ExecutionException | TimeoutException missing) { /* Update IMU without a capture. */ }
        long imu=ByteBuffer.wrap(frame.bytes).order(ByteOrder.LITTLE_ENDIAN).getLong(1);
        long epoch=checkedEpoch(head,imu,s.headEpoch);
        if (epoch<0) throw new ProtocolFailure();
        if (epoch==0) return frame.bytes;
        s.headEpoch=epoch;
        byte[] result=Arrays.copyOf(frame.bytes,frame.bytes.length+64);
        result[0]+=0x10;
        System.arraycopy(head,8,result,frame.bytes.length,64);
        return result;
    }

    // Clear derivatives and support constraints without losing calibration.
    // A brief XR loss may be shorter than the 250 ms body expiry, and a
    // freshly bound VR process can reuse the previous numeric space epoch.
    private static void forgetBody(Session s,InputStream input,OutputStream output) throws IOException {
        if (s.solverOwner==null) return;
        output.write(0x32);
        output.flush();
        expect(input,0x65);
        s.solverOwner=null;
    }

    private void solve(Session s,Motion job,InputStream input,OutputStream output)
            throws IOException,InterruptedException {
        if (job.observe && (!s.queue.isEmpty() || !s.observation.allowed(job.stamp))) return;
        byte[] motion=null;
        try { motion=job.head.get(50,TimeUnit.MILLISECONDS); }
        catch (ExecutionException | TimeoutException missing) { /* Invalidate below. */ }
        if (s.cancelled || !s.calibrated || s.capture!=job.capture || s.source!=job.source) return;
        long t=now.getAsLong();
        byte[] pose=null;
        if (motion!=null && motion.length==MOTION_BYTES && t>=job.when && t-job.when<=MAX_AGE_NS) {
            ByteBuffer buf=ByteBuffer.wrap(motion).order(ByteOrder.LITTLE_ENDIAN);
            long epoch=buf.getLong();
            if (epoch<=0 || buf.getLong()!=job.stamp) {
                if (!job.observe) {
                    forgetBody(s,input,output);
                    job.source.solved(null);
                }
                return;
            }
            if (job.observe && (s.solverOwner!=job.source || t-job.stamp>15000000L ||
                    !s.queue.isEmpty())) return;
            if (s.solverOwner!=job.source) {
                forgetBody(s,input,output);
                s.solverOwner=job.source;
            }
            output.write(job.observe?0x31:0x30);
            output.write(motion);
            output.flush();
            int tag=input.read();
            if (job.observe) {
                if (tag!=0x64 && tag!=0x62) throw new ProtocolFailure();
                if (tag==0x64) ++s.observations;
                s.observation.finished(job.stamp,now.getAsLong());
                return;
            }
            if (tag==0x61) {
                pose=readBlock(input,BODY_BYTES);
                ByteBuffer check=ByteBuffer.wrap(pose).order(ByteOrder.LITTLE_ENDIAN);
                if (check.getLong()!=epoch || check.getLong(16)!=job.stamp)
                    throw new ProtocolFailure();
                long finished=now.getAsLong();
                s.observation.finished(job.stamp,finished);
                if (finished<job.stamp || finished-job.stamp>=250000000L) {
                    ++s.overdue;
                    pose=null;
                }
            } else if (tag!=0x62) throw new ProtocolFailure();
        }
        if (!job.observe && !s.cancelled && s.calibrated && s.capture==job.capture && s.source==job.source) {
            if (pose==null) {
                ++s.missing;
                forgetBody(s,input,output);
            }
            else ++s.solved;
            job.source.solved(pose);
        }
    }

    private void process(Session s) {
        Process process = null;
        Guard guard = null;
        int[] accepted = new int[2];
        StageCount counter=null;
        String operation="launch";
        try {
            s.startup=operation;
            process = launcher.start();
            s.guard = guard = new Guard(process);
            guard.arm(30000);
            if (s.cancelled) return;
            s.startup=operation="streams";
            try (InputStream input = process.getInputStream(); OutputStream output = process.getOutputStream()) {
                s.startup=operation="header";
                output.write(s.header);
                output.flush();
                Arrays.fill(s.header, (byte)0);
                s.startup=operation="initialize";
                expect(input, 0x70);
                s.startup=operation="height";
                int height=launcher.heightCm();
                if (height>=100 && height<=250) {
                    output.write(0x21);
                    output.write(height);
                    output.flush();
                    expect(input,0x63);
                }
                if (!s.cancelled) {
                    s.startup="ready";
                    s.ready = true;
                    monitor.event("DK input ready");
                }
                long previous = now.getAsLong();
                while (!s.cancelled) {
                    operation="wait";
                    Frame frame = s.queue.poll(2, TimeUnit.SECONDS);
                    if (s.cancelled || frame == END) break;
                    if (frame == null) throw new IOException();
                    if (frame instanceof Motion) {
                        operation="body";
                        guard.arm(2000);
                        try { solve(s,(Motion)frame,input,output); }
                        finally { if (!((Motion)frame).observe) s.solving.set(false); }
                        guard.arm(4000);
                        continue;
                    }
                    if (frame instanceof Command) {
                        operation="stage";
                        Command command=(Command)frame;
                        guard.arm(4000);
                        output.write(command.bytes);
                        output.flush();
                        Result result=result(input,command.next);
                        if ((command.next==1 && s.phase!=1) || command.next>=4) s.headEpoch=0;
                        if (command.next==0 && s.phase==3 && result.calibrated)
                            monitor.event("DK calibrated, slot roles="+result.firstRole+"/"+result.secondRole);
                        s.phase=command.next>=4?0:command.next;
                        counter=command.counter;
                        s.calibrated=result.calibrated;
                        command.finish(result);
                        s.commands.remove(command);
                        guard.arm(4000);
                        continue;
                    }
                    operation="head";
                    byte[] bytes=withHead(s,frame);
                    if (s.cancelled) break;
                    long t = now.getAsLong();
                    long age = t - frame.when;
                    if (age < 0 || age > MAX_AGE_NS) {
                        s.discarded.incrementAndGet();
                        continue;
                    }
                    operation="frame";
                    guard.arm(2000);
                    output.write(bytes);
                    output.flush();
                    int ack=input.read();
                    // A plain IMU acknowledgement for a headed frame means
                    // algRecordImuData declined it. Never count those records.
                    if (ack!=0x40+bytes[0] && ack!=0x40+frame.bytes[0]) throw new ProtocolFailure();
                    if (counter!=null && (ack==0x51 || ack==0x52))
                        counter.acknowledge(frame.bytes[0]-1);
                    guard.arm(4000);
                    ++accepted[frame.bytes[0]-1];
                    if (t-previous >= 5000000000L) {
                        report(s, accepted);
                        previous = t;
                    }
                }
                operation="release";
                guard.arm(1500);
                output.write(0);
                output.flush();
                expect(input, 0x7e);
            }
            operation="exit";
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS) || process.exitValue() != 0)
                throw new IOException();
            report(s, accepted);
            monitor.event("DK input released");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            s.ready=false;
            unavailable(operation,"interrupted",process,guard);
        } catch (IOException | RuntimeException | LinkageError failure) {
            s.ready=false;
            unavailable(operation,failure instanceof ProtocolFailure?"protocol":
                failure instanceof IOException?"io":failure instanceof LinkageError?"linkage":"runtime",process,guard);
        } finally {
            s.cancel();
            if (process != null) {
                if (process.isAlive()) process.destroyForcibly();
                try { process.waitFor(1500, TimeUnit.MILLISECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            if (guard != null) guard.close();
            s.guard = null;
        }
    }

    private void unavailable(String operation,String reason,Process process,Guard guard) {
        String exit="none";
        if (process!=null) try { exit=Integer.toString(process.exitValue()); }
        catch (IllegalThreadStateException running) {
            exit="running";
            // Pipe EOF may arrive just before Android reaps the child. On
            // the input thread only, collect the actual startup failure code.
            if ("initialize".equals(operation) && "protocol".equals(reason)) try {
                if (process.waitFor(200,TimeUnit.MILLISECONDS)) exit=Integer.toString(process.exitValue());
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            catch (IllegalThreadStateException ignored) {}
        }
        // Fixed stage/category names and an exit status are sufficient to
        // diagnose native startup without exposing paths or exception text.
        monitor.event("DK input unavailable operation="+operation+" reason="+reason+
            " exit="+exit+" deadline="+(guard!=null && guard.expired()));
    }

    private void report(Session s, int[] accepted) {
        monitor.event("DK input acceptedA=" + accepted[0] + " acceptedB=" + accepted[1]
                + " skipped=" + s.discarded.getAndSet(0));
        int busy=s.busy.getAndSet(0);
        if (s.solved!=0 || s.missing!=0 || s.observations!=0 || busy!=0) {
            monitor.event("DK body solved="+s.solved+" unavailable="+s.missing+" expired="+s.overdue
                    +" busy="+busy+" observations="+s.observations);
            s.solved=s.missing=s.overdue=s.observations=0;
        }
        accepted[0] = accepted[1] = 0;
    }
}
