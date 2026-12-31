package dev.qph.swift;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

public final class SwiftServiceTest extends Context {
    private static final String PACKAGE="com.pvr.swift";
    private static final String NAME="com.pvr.swift.service.SwiftService";
    private Intent received;
    private int starts, stops;
    private RuntimeException failure;
    public String getPackageName() { return PACKAGE; }
    public ComponentName startService(Intent intent) {
        if (failure!=null) throw failure;
        received=intent;
        starts++;
        return intent.getComponent();
    }
    public boolean stopService(Intent intent) {
        if (failure!=null) throw failure;
        received=intent;
        stops++;
        return true;
    }

    public static void main(String[] args) {
        SwiftServiceTest context=new SwiftServiceTest();
        ComponentName own=new ComponentName(PACKAGE,NAME);
        Intent request=new Intent().setComponent(own);
        for (ComponentName other:new ComponentName[]{null,new ComponentName("dev.qph.swiftapp",NAME),
                new ComponentName(PACKAGE,"Other"),new ComponentName("com.pvr.btperipheral","KeepAliveService")}) {
            assert SwiftServiceCompat.start(context,new Intent().setComponent(other),true)==null;
            SwiftServiceCompat.release(context,other);
        }
        assert SwiftServiceCompat.start(context,request,false)==null;
        assert SwiftServiceCompat.start(context,null,true)==null;
        assert context.starts==0 && context.stops==0;
        assert SwiftServiceCompat.start(context,request,true)==own;
        assert context.received==request && context.starts==1;
        SwiftServiceCompat.release(context,own);
        assert context.received.getComponent()==own && context.stops==1;
        for (RuntimeException failure:new RuntimeException[]{new IllegalStateException(),new SecurityException()}) {
            context.failure=failure;
            assert SwiftServiceCompat.start(context,request,true)==null;
            SwiftServiceCompat.release(context,own);
        }
        assert context.starts==1 && context.stops==1;
        System.out.println("PASS V2 private service: original intent, unsupported radio, isolation and denial");
    }
}
