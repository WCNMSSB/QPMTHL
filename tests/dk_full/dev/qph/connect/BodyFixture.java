package dev.qph.connect;

import android.os.SystemClock;
import java.io.*;
import java.nio.*;
import java.util.Arrays;

/** JVM to Android linker pipe. The other end runs the four JNI calls from
 * the signed adapter. All conversions and validation stay on that side. */
public final class BodyFixture {
    private static Process child;
    private static DataInputStream input;
    private static OutputStream output;
    public static byte[] latest,ids;
    public static int reports;
    private static ByteBuffer little(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static synchronized byte[] call(char code,byte[] request) {
        try {
            output.write(code);
            if (request!=null) output.write(request);
            output.flush();
            int n=Integer.reverseBytes(input.readInt());
            assert n>=0 && n<=5768;
            if (n==0) return null;
            byte[] bytes=new byte[n];
            input.readFully(bytes);
            return bytes;
        } catch (IOException failure) { throw new AssertionError("adapter command "+code,failure); }
    }
    public static void open(String linker,String exe,String libraries) throws Exception {
        ProcessBuilder command=new ProcessBuilder(linker,exe);
        String capture=System.getProperty("qph.capture");
        if (capture!=null) command.command().add(capture);
        command.environment().clear();
        command.environment().put("LD_LIBRARY_PATH",libraries);
        child=command.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        input=new DataInputStream(child.getInputStream());
        output=child.getOutputStream();
        // Align the desktop JVM with Android CLOCK_BOOTTIME. Choose the
        // shortest round trip and err slightly into history.
        long best=Long.MAX_VALUE;
        for (int i=0;i<12;i++) {
            long t=System.nanoTime();
            long now=ByteBuffer.wrap(call('T',null)).order(ByteOrder.LITTLE_ENDIAN).getLong();
            long end=System.nanoTime();
            if (end-t<best) {
                best=end-t;
                SystemClock.offset=now-end-1000000;
            }
        }
        assert best<20000000;
    }
    public static void close() throws Exception {
        output.close();
        assert child.waitFor(5,java.util.concurrent.TimeUnit.SECONDS) && child.exitValue()==0;
    }
    public static void scene(double height,double l,double r,int tracked) {
        scene(0,height,0,0,l,r,tracked);
    }
    public static void scene(double x,double y,double z,double yaw,double l,double r,int tracked) {
        ByteBuffer scene=little(85);
        for (int i=0;i<3;i++) {
            double q=i==0?yaw:0;
            scene.putFloat(0).putFloat((float)Math.sin(q/2)).putFloat(0).putFloat((float)Math.cos(q/2));
            scene.putFloat((float)(x+(i==0?0:i==1?-.30:.30)));
            scene.putFloat((float)(i==0?y:i==1?l:r));
            scene.putFloat((float)(z-(i==0?0:.22)));
        }
        call('S',scene.put((byte)tracked).array());
    }
    public static int[] prompt(boolean prompt) {
        ByteBuffer result=ByteBuffer.wrap(call('C',new byte[]{(byte)(prompt?1:0)})).order(ByteOrder.LITTLE_ENDIAN);
        assert result.remaining()==8;
        return new int[]{result.getInt(),result.getInt()};
    }
    public static void beginHistory(long start,boolean travel) {
        call(travel?'W':'A',little(8).putLong(start+SystemClock.offset).array());
    }
    public static int endHistory() {
        return ByteBuffer.wrap(call('B',null)).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }
    public static void recenter() { call('E',null); }
    public static byte[] poll() { return call('P',null); }
    public static void publish(int[] selected) {
        int count=selected==null?0:selected.length;
        ByteBuffer b=little(1+4*count).put((byte)(selected==null?255:count));
        if (selected!=null) for (int id:selected) b.putInt(id);
        ids=call('I',b.array());
        if (count!=2) latest=null;
    }
    public static byte[] head(long stamp) { return call('H',little(8).putLong(stamp).array()); }
    public static byte[] motion(long stamp) { return call('M',little(8).putLong(stamp).array()); }
    public static void frame(byte[] bytes) {
        if (bytes==null) call('F',new byte[]{0});
        else {
            assert bytes.length==5768;
            call('F',little(5769).put((byte)1).put(bytes).array());
            ++reports;
        }
        latest=bytes;
    }
    public static ByteBuffer read() {
        byte[] knots=poll();
        if (knots==null) return null;
        assert knots.length==5760 && latest!=null;
        assert Arrays.equals(knots,Arrays.copyOfRange(latest,8,5768));
        return ByteBuffer.wrap(knots).order(ByteOrder.LITTLE_ENDIAN);
    }
}
