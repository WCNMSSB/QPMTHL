package android.content;
import java.util.HashMap;
public class Intent {
    public String action,category;
    public Class<?> target;
    public int flags;
    private final HashMap<String,Long> values=new HashMap<>();
    public Intent() {}
    public Intent(Context context,Class<?> type) { target=type; }
    public Intent setAction(String value) { action=value; return this; }
    public String getAction() { return action; }
    public Intent addCategory(String value) { category=value; return this; }
    public boolean hasCategory(String value) { return value.equals(category); }
    public Intent addFlags(int value) { flags|=value; return this; }
    public Intent putExtra(String name,long value) { values.put(name,value); return this; }
    public long getLongExtra(String name,long absent) { return values.getOrDefault(name,absent); }
}
