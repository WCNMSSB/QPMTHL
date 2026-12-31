package android.content;

import android.os.Parcelable;
import java.util.*;

public class Intent {
    public static final String ACTION_BOOT_COMPLETED="android.intent.action.BOOT_COMPLETED";
    public static final String ACTION_MY_PACKAGE_REPLACED="android.intent.action.MY_PACKAGE_REPLACED";
    public ComponentName target;
    private String action,pkg;
    private final Map<String,Object> extras=new HashMap<>();
    public Intent() {}
    public Intent(String action) { this.action=action; }
    public Intent(Context ctx,Class<?> cls) { setClassName(ctx,cls.getName()); }
    public Intent setClassName(Context ctx,String name) {
        target=new ComponentName(ctx.getPackageName(),name);return this;
    }
    public Intent setClassName(String pkg,String name) { target=new ComponentName(pkg,name);return this; }
    public Intent setComponent(ComponentName component) { target=component;return this; }
    public ComponentName getComponent() { return target; }
    public String category;
    public Intent addCategory(String value) { category=value;return this; }
    public Intent putExtra(String key,boolean value) { extras.put(key,value);return this; }
    public Intent putExtra(String key,String value) { extras.put(key,value);return this; }
    public boolean getBooleanExtra(String key,boolean fallback) { return (boolean)extras.getOrDefault(key,fallback); }
    public String getStringExtra(String key) { return (String)extras.get(key); }
    public void removeExtra(String key) { extras.remove(key); }
    public int flags;
    public Intent addFlags(int value) { flags|=value;return this; }
    public Intent setFlags(int value) { flags=value;return this; }
    public Intent setAction(String value) { action=value;return this; }
    public Intent putExtras(Intent original) { extras.putAll(original.extras);return this; }
    public Intent setPackage(String p) { pkg=p;return this; }
    public String getAction() { return action; }
    public String getPackage() { return pkg; }
    public Intent putExtra(String key,int value) { extras.put(key,value);return this; }
    public Intent putExtra(String key,Parcelable value) { extras.put(key,value);return this; }
    public <T> T getParcelableExtra(String key,Class<T> type) { return type.cast(extras.get(key)); }
    public int getIntExtra(String key,int fallback) { return (int)extras.getOrDefault(key,fallback); }
}
