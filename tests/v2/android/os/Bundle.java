package android.os;

import java.util.HashMap;

public final class Bundle {
    private final HashMap<String,Boolean> flags=new HashMap<>();
    public boolean getBoolean(String key,boolean absent) { return flags.getOrDefault(key,absent); }
    public void putBoolean(String key,boolean value) { flags.put(key,value); }
}
