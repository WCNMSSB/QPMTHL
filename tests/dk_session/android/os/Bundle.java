package android.os;
import java.util.HashMap;
public final class Bundle {
    private final HashMap<String,Object> data = new HashMap<>();
    public int getInt(String key, int fallback) { return (Integer)data.getOrDefault(key,fallback); }
    public void putInt(String key, int value) { data.put(key,value); }
    public int[] getIntArray(String key) { return (int[])data.get(key); }
    public void putIntArray(String key,int[] value) { data.put(key,value.clone()); }
    public long getLong(String key,long fallback) { return (Long)data.getOrDefault(key,fallback); }
    public void putLong(String key,long value) { data.put(key,value); }
    public byte[] getByteArray(String key) { return (byte[])data.get(key); }
    public void putByteArray(String key,byte[] value) { data.put(key,value==null?null:value.clone()); }
}
