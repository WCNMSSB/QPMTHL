package android.content;

public class Intent {
    private ComponentName target;
    private String action, pkg;
    public int flags;
    public String category,key,value;
    public Intent() {}
    public Intent(String value) { action=value; }
    public String getAction() { return action; }
    public String getPackage() { return pkg; }
    public Intent setPackage(String value) { pkg=value; return this; }
    public ComponentName getComponent() { return target; }
    public Intent setComponent(ComponentName value) { target=value; return this; }
    public Intent setClassName(Context app,String cls) {
        return setComponent(new ComponentName(app.getPackageName(),cls));
    }
    public Intent setClassName(String app,String cls) {
        return setComponent(new ComponentName(app,cls));
    }
    public Intent addFlags(int mask) { flags|=mask; return this; }
    public Intent addCategory(String name) { category=name; return this; }
    public Intent putExtra(String name,String data) {
        assert key==null;
        key=name; value=data;
        return this;
    }
}
