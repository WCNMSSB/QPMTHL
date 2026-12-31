package dev.qph.connect;
final class BodyState {
    static int[] latest;
    static int publications;
    static byte[] pose;
    static long stamp;
    static byte[] motion,frame;
    static byte[] motion(long time) { stamp=time; return motion; }
    static void frame(byte[] data) { frame=data; }
    static byte[] head(long time) { stamp=time; return pose; }
    static void publish(int[] ids) { if (ids==null) frame=null; latest = ids == null ? null : ids.clone(); ++publications; }
}
