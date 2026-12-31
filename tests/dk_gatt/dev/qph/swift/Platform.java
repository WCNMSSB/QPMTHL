package dev.qph.swift;
public class Platform {
    static boolean permission=true;
    static int home=1;
    static Peripheral owner;
    public static Peripheral dk() { return owner; }
    public static boolean allowed(String permissionName) { return permission; }
    public static int homeVersion() { return home; }
    public static boolean bluetoothEnabled(android.bluetooth.BluetoothAdapter bt) { return bt!=null && bt.enabled; }
    public static void message(String message) { throw new AssertionError(message); }
}
