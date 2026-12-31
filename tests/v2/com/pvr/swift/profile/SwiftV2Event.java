package com.pvr.swift.profile;

public class SwiftV2Event {
    public int count;
    public Float cm;
    public Integer abnormal;
    public boolean denied;
    public SwiftV2Event addEventParam(String name,Object value) {
        if (name.equals("height_diff")) cm=(Float)value;
        else if (name.equals("is_abnormal")) abnormal=(Integer)value;
        else throw new AssertionError(name);
        return this;
    }
    public void report() {
        count++;
        if (denied) throw new SecurityException();
        assert Float.isFinite(cm) && abnormal!=null;
    }
}
