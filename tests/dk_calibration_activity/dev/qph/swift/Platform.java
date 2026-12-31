package dev.qph.swift;
import android.app.Application;
import android.os.Handler;
public class Platform {
    static final Application application=new Application();
    static final Handler main=new Handler();
    static int messages;
    public static Application app() { return application; }
    public static Handler handler() { return main; }
    public static void message(String text) { assert !text.isEmpty(); ++messages; }
}
