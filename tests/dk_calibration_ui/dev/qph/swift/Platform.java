package dev.qph.swift;
public final class Platform {
    static final String TAG="test";
    static final Peripheral owner=new Peripheral();
    static Peripheral dk() { return owner; }
    public static android.os.Handler handler() { return new android.os.Handler(); }
    static String message;
    static void message(String text) { message=text; }
}
