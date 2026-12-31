package dev.qph.connect;

import android.util.Log;

/** App-private bridge between the authenticated VR binding and the OpenXR adapter. */
final class BodyState {
    private static boolean available;
    private static boolean headAvailable=true;
    static {
        try { System.loadLibrary("pico_openxr_loader"); available = true; }
        catch (LinkageError unavailable) {
            available = false;
            Log.w("Q3Connect","DK state bridge unavailable");
        }
    }
    static void publish(int[] ids) {
        if (available) try { snapshot(ids); }
        catch (LinkageError unavailable) {
            available = false;
            Log.w("Q3Connect","DK state bridge unavailable");
        }
    }
    private static native void snapshot(int[] ids);
    static byte[] head(long time) {
        if (available && headAvailable) try { return locateHead(time); }
        catch (LinkageError unavailable) {
            headAvailable=false;
            Log.w("Q3Connect","DK head bridge unavailable");
        }
        return null;
    }
    private static native byte[] locateHead(long time);
    static byte[] motion(long time) {
        if (available) try { return locateMotion(time); }
        catch (LinkageError unavailable) { Log.w("Q3Connect","DK motion bridge unavailable"); }
        return null;
    }
    static void frame(byte[] data) {
        if (available) try { joints(data); }
        catch (LinkageError unavailable) { Log.w("Q3Connect","DK joint bridge unavailable"); }
    }
    private static native byte[] locateMotion(long time);
    private static native void joints(byte[] frame);
}
