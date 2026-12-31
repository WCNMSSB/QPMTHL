package dev.qph.swift;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.os.Bundle;
import java.io.File;
import java.util.concurrent.TimeUnit;

/** Host tests use the production Platform and an independent process for cold starts. */
public final class SwiftUiTest {
    private static void reopen(File directory,int expected) throws Exception {
        Process child=new ProcessBuilder(System.getProperty("java.home")+"/bin/java","-ea","-cp",
                System.getProperty("java.class.path"),SwiftUiTest.class.getName(),
                directory.getAbsolutePath(),String.valueOf(expected)).inheritIO().start();
        try {
            assert child.waitFor(30,TimeUnit.SECONDS) && child.exitValue()==0;
        } finally {
            child.destroyForcibly();
        }
    }
    private static void checkSwitch(int index) {
        Activity source=new Activity();
        Platform.switchUi(source,index);
        assert source.finishing && Platform.homeVersion()==index+1;
        ComponentName target=source.launched.getComponent();
        assert "com.pvr.swift".equals(target.getPackageName());
        assert "com.pvr.swift.MainActivity".equals(target.getClassName());
        Platform.switchUi(source,1-index);
        assert Platform.homeVersion()==index+1;
    }
    public static void main(String[] args) throws Exception {
        File dir=new File(args[0]);
        Application app=new Application(dir);
        Platform.init(app);
        assert "5.15.4".equals(Platform.puiVersion());
        assert "c000_rf01_bv1.0.1_sv5.15.4_202601232111_sparrow_b8046_user".equals(Platform.internalVersion());
        assert Platform.supportsUi(1) && Platform.supportsUi(2);
        assert !Platform.supportsUi(0) && !Platform.supportsUi(3);
        assert Platform.coverVersion()!=1 && Platform.coverVersion()!=2;
        assert !Platform.supports(2) && Platform.transport()==1;
        if (args.length==2) {
            assert Platform.homeVersion()==Integer.parseInt(args[1]);
            return;
        }
        assert Platform.homeVersion()==2;
        assert !Platform.offerStorageRequest(null);
        Activity page=new Activity();
        assert Platform.offerStorageRequest(page);
        assert !Platform.offerStorageRequest(page);
        Platform callbacks=new Platform();
        Bundle saved=new Bundle();
        callbacks.onActivitySaveInstanceState(page,saved);
        Activity restored=new Activity();
        callbacks.onActivityCreated(restored,saved);
        assert !Platform.offerStorageRequest(restored);
        Activity fresh=new Activity();
        callbacks.onActivityCreated(fresh,null);
        assert Platform.offerStorageRequest(fresh);
        Bundle noRequest=new Bundle();
        callbacks.onActivitySaveInstanceState(new Activity(),noRequest);
        Activity unasked=new Activity();
        callbacks.onActivityCreated(unasked,noRequest);
        assert Platform.offerStorageRequest(unasked);
        assert Platform.offerStorageRequest(new Activity());
        Activity old=new Activity();
        old.finishing=true;
        assert !Platform.offerStorageRequest(old);
        old.finishing=false;
        old.destroyed=true;
        assert !Platform.offerStorageRequest(old);
        for (int state:new int[]{-1,-2,0,3,Integer.MAX_VALUE}) assert Platform.uiCalibration(state)==0;
        assert Platform.uiCalibration(1)==1 && Platform.uiCalibration(2)==2;
        System.out.println("PASS Swift storage request once per home window and calibration UI on missing client");
        assert !Platform.setConfig(SwiftSettings.HOME,"0");
        assert !Platform.setConfig(SwiftSettings.HOME,"3");
        assert Platform.setConfig(SwiftSettings.WEAR,"2") && Platform.setConfig(SwiftSettings.LIMIT,"5");
        Platform.chooseDeveloper();
        assert Platform.dk().lastHome==1;
        Platform.finishDkCalibration(null);
        assert Platform.dk().finishes==1;
        reopen(dir,1);
        Platform.chooseRetail();
        assert Platform.dk().lastHome==2;
        reopen(dir,2);
        checkSwitch(0);
        reopen(dir,1);
        Activity ignored=new Activity();
        for (int index:new int[]{-1,0,2,Integer.MAX_VALUE}) Platform.switchUi(ignored,index);
        ignored.destroyed=true;
        Platform.switchUi(ignored,1);
        Platform.switchUi(null,1);
        assert ignored.launched==null && Platform.homeVersion()==1;
        Activity denied=new Activity();
        denied.refused=true;
        Platform.switchUi(denied,1);
        assert !denied.finishing && denied.launched==null && Platform.homeVersion()==1;
        assert Platform.dk().lastHome==1;
        reopen(dir,1);
        checkSwitch(1);
        reopen(dir,2);
        assert "2".equals(Platform.getConfig(SwiftSettings.WEAR));
        assert "5".equals(Platform.getConfig(SwiftSettings.LIMIT));
        app.getPackageManager().ble=false;
        assert Platform.supportsUi(2) && !Platform.supportsUi(1) && Platform.homeVersion()==2;
        Platform.switchUi(ignored=new Activity(),0);
        assert ignored.launched==null && !Platform.supports(2) && Platform.transport()==-1;
        System.out.println("PASS PICO 4 Ultra 5.15.4, V2 UI with no receiver, V1/V2 choice, cold starts and denial");
    }
}
