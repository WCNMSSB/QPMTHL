package android.content.pm;

public class PackageManager {
    public boolean ble=true;
    public ProviderInfo provider;
    public ProviderInfo resolveContentProvider(String authority,int flags) {
        assert "com.pvr.swift.fit".equals(authority) && flags==0;
        return provider;
    }
    public boolean hasSystemFeature(String feature) {
        assert "android.hardware.bluetooth_le".equals(feature);
        return ble;
    }
}
