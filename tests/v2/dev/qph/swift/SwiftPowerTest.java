package dev.qph.swift;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.PowerManager;
import java.io.File;

/** No component starts or Android settings writes are available to this test. */
public final class SwiftPowerTest {
    public static void main(String[] args) {
        assert Platform.powerMode()==-1;
        assert !Platform.hasHeightUi();
        assert Platform.handler()!=null && Platform.handler()==Platform.handler();
        Application app=new Application(new File(args[0]));
        Platform.init(app);
        PowerManager power=app.power;
        assert Platform.powerMode()==1;
        app.power=null;
        assert Platform.powerMode()==-1;
        app.power=power;
        app.denyPower=true;
        assert Platform.powerMode()==-1;
        app.denyPower=false;
        ContentObserver first=new ContentObserver(), second=new ContentObserver();
        Platform.observePower(null);
        assert app.registered==null;
        Platform.observePower(first);
        Platform.observePower(first);
        assert app.registrations==1;
        BroadcastReceiver old=app.registered;
        Intent changed=new Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        old.onReceive(app,changed);
        power.saving=true;
        old.onReceive(app,null);
        old.onReceive(app,new Intent("invalid"));
        assert first.changes==0 && Platform.powerMode()==0;
        old.onReceive(app,changed);
        old.onReceive(app,changed);
        assert first.changes==1;
        Platform.observePower(second);
        assert app.registrations==2 && old!=app.registered;
        Platform.releasePower(first);
        power.saving=false;
        old.onReceive(app,changed);
        assert first.changes==1;
        power.denied=true;
        app.registered.onReceive(app,changed);
        assert Platform.powerMode()==-1 && second.changes==0;
        power.denied=false;
        app.registered.onReceive(app,changed);
        assert Platform.powerMode()==1 && second.changes==1;
        BroadcastReceiver stale=app.registered;
        app.rejectReceiver=true;
        Platform.releasePower(second);
        Platform.releasePower(second);
        power.saving=true;
        stale.onReceive(app,changed);
        assert second.changes==1;
        Platform.observePower(second);
        assert app.registered==null && !Platform.supports(2);
        System.out.println("PASS Swift power service: Android power saver, unknown and denied, observer lifecycle");
    }
}
