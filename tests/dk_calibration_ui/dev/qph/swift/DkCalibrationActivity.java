package dev.qph.swift;
import android.view.View;
public final class DkCalibrationActivity {
    public static boolean refused,owned;
    public static int launches;
    public static Runnable unavailable,closed;
    static boolean launch(View panel,Runnable ready,Runnable close,Runnable failure) {
        ++launches;
        if (refused) return false;
        assert !owned;
        owned=true;
        closed=close;
        unavailable=failure;
        return true;
    }
    static boolean ownsCalibration() { return owned; }
    static void close() { owned=false; }
    public static void failed() { owned=false; unavailable.run(); }
    public static void cancelled() { owned=false; closed.run(); }
}
