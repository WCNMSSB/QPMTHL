package android.content;

import java.util.HashMap;

public class ContentValues {
    private final HashMap<String,Object> entries=new HashMap<>();
    public ContentValues(int size) {}
    public int size() { return entries.size(); }
    public Object get(String key) { return entries.get(key); }
    public void put(String key,Integer value) { entries.put(key,value); }
    public void put(String key,String value) { entries.put(key,value); }
}
