package android.content.pm;

public class PackageManager {
    public boolean hasSystemFeature(String feature) { return "android.hardware.bluetooth_le".equals(feature); }
    public static class NameNotFoundException extends Exception {}
    public boolean same = true, installed = true;
    public int checkSignatures(String a, String b) {
        return same ? 0 : -1;
    }
    public int getPackageUid(String name,int flags) throws NameNotFoundException {
        if (!installed) throw new NameNotFoundException();
        if ("com.pvr.swift".equals(name)) return 42;
        if ("com.picovr.picostreamassistant".equals(name)) return 73;
        throw new AssertionError();
    }
}
