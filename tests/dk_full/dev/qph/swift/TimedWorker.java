package dev.qph.swift;

import java.io.*;
import java.util.concurrent.TimeUnit;

/** Time the real worker pipes. Read only ACK types and byte counts, never
 * log IMU, factory or pose contents. This class exists only on the host. */
final class TimedWorker extends Process {
    final Process child;
    final InputStream input;
    volatile long frames, motion, bodies, rejected, observed, clears, maxFrame, maxBody, maxWrite;
    private long start;
    private int command;
    private final OutputStream output;
    TimedWorker(Process p) {
        child=p;
        output=new FilterOutputStream(p.getOutputStream()) {
            private void begin(int op) {
                if (start==0) {
                    command=op;
                    start=System.nanoTime();
                }
            }
            @Override public void write(int op) throws IOException { begin(op); out.write(op); }
            @Override public void write(byte[] b,int off,int n) throws IOException {
                if (n>0) begin(b[off]&255);
                out.write(b,off,n);
            }
            @Override public void flush() throws IOException {
                out.flush();
                if (start!=0) maxWrite=Math.max(maxWrite,System.nanoTime()-start);
            }
        };
        input=new FilterInputStream(p.getInputStream()) {
            private int remaining;
            private void end() {
                if (start==0) return;
                long elapsed=System.nanoTime()-start;
                if (command==0x30) {
                    ++motion;
                    maxBody=Math.max(maxBody,elapsed);
                } else if (command==1 || command==2) {
                    ++frames;
                    maxFrame=Math.max(maxFrame,elapsed);
                }
                if (elapsed>50000000L && (command==0x30 || command==0x31 || command==1 || command==2))
                    System.out.println("DK delayed worker op="+command+" elapsedMs="+elapsed/1000000L);
                start=0;
            }
            @Override public int read() throws IOException {
                int code=in.read();
                if (code==0x61) { assert command==0x30; ++bodies; remaining=5768; }
                else if (code==0x60) remaining=14;
                else {
                    if (code==0x62) ++rejected;
                    if (code==0x64) { assert command==0x31; ++observed; }
                    if (code==0x65) { assert command==0x32; ++clears; }
                    end();
                }
                return code;
            }
            @Override public int read(byte[] b,int off,int n) throws IOException {
                int count=in.read(b,off,n);
                if (count>0) {
                    remaining-=count;
                    assert remaining>=0;
                    if (remaining==0) end();
                }
                return count;
            }
        };
    }
    void report() {
        System.out.printf("DK pipe IMU=%d motion=%d bodies=%d observations=%d unavailable=%d peak write/IMU/motion ms=%d/%d/%d%n",
                frames,motion,bodies,observed,rejected,maxWrite/1000000,maxFrame/1000000,maxBody/1000000);
    }
    @Override public InputStream getInputStream() { return input; }
    @Override public OutputStream getOutputStream() { return output; }
    @Override public InputStream getErrorStream() { return child.getErrorStream(); }
    @Override public void destroy() { child.destroy(); }
    @Override public Process destroyForcibly() { child.destroyForcibly(); return this; }
    @Override public boolean isAlive() { return child.isAlive(); }
    @Override public int waitFor() throws InterruptedException { return child.waitFor(); }
    @Override public boolean waitFor(long n,TimeUnit unit) throws InterruptedException { return child.waitFor(n,unit); }
    @Override public int exitValue() { return child.exitValue(); }
}
