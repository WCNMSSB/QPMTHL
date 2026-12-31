package dev.qph.swift;

import java.io.*;
import java.nio.*;
import java.util.concurrent.TimeUnit;

/** Forward JNI across the host JVM / Android linker boundary. The real
 * DkWindowHead owns requests and executes pump on its worker thread. */
final class WindowFixture {
    static volatile boolean supported=true;
    static volatile int attempts,closed,locations;
    static volatile Throwable failure;
    static volatile byte[] view;
    private static String linker,executable,path;
    private static Process child;
    private static DataInputStream input;
    private static OutputStream output;
    private static long token;
    static void setup(String[] args) {
        linker=args[0];
        executable=args[8];
        path=args[9];
        scene(1.7);
    }
    static void scene(double y) {
        view=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(0).putFloat(0).putFloat(0).putFloat(1)
                .putFloat(0).putFloat((float)y).putFloat(0).array();
    }
    // A new Android child loads the packaged JNI. Its pump callback yields
    // to the real Java owner, including nested locateHead calls.
    private static int pump(int state,long lease) throws Exception {
        try {
            if (state==2) {
                assert child==null && lease>token;
                token=lease;
                ++attempts;
                ProcessBuilder pb=new ProcessBuilder(linker,executable,supported?"1":"0",Long.toString(lease));
                pb.environment().clear();
                pb.environment().put("LD_LIBRARY_PATH",path);
                child=pb.redirectError(ProcessBuilder.Redirect.INHERIT).start();
                input=new DataInputStream(child.getInputStream());
                output=child.getOutputStream();
            } else {
                assert lease==token && (state==1 || state==0);
                output.write(state!=0?'C':'Q');
                output.flush();
            }
            int code=input.readUnsignedByte();
            if (code=='Z') {
                output.close();
                assert child.waitFor(5,TimeUnit.SECONDS) && child.exitValue()==0;
                input.close();
                child=null;
                ++closed;
                return -1;
            }
            assert code=='A' || code=='I';
            return code=='A'?1:0;
        } catch (Throwable error) {
            failure=error;
            if (child!=null) child.destroyForcibly();
            throw error;
        }
    }
    private static byte[] locate(long lease,long stamp) throws IOException {
        assert lease==token;
        output.write(ByteBuffer.allocate(37).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte)'H').putLong(stamp).put(view).array());
        output.flush();
        int size=input.readUnsignedByte();
        if (size==0) return null;
        assert size==72;
        byte[] bytes=new byte[size];
        input.readFully(bytes);
        ++locations;
        return bytes;
    }
}
