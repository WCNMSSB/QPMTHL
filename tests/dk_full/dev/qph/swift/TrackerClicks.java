package dev.qph.swift;
import android.app.Activity;
import android.content.*;
import android.view.View;
import android.os.Handler;
import com.pvr.swift.fragment.ConnectFragment;
import java.io.*;
import java.util.concurrent.*;
import static dev.qph.swift.DexReplay.zero;

/** Supply Android layout, LiveData, settings and SDK boundaries. Execute
 * actual packaged V1 intent routing, visibility, listeners and setup checks. */
final class TrackerClicks {
    final DexReplay d;
    final OperationTest t;
    final ConnectFragment f;
    final Object vm=new Object();
    final View root=new View();
    final String tracker="com.pvr.swift";
    int opens,missing;
    boolean prefix, loaded=true;
    String caller;
    TrackerClicks(File apk,OperationTest t) throws IOException {
        this.t=t;
        this.f=t.fragment;
        d=new DexReplay(apk);
        d.ignore("FragmentActivity.onCreate FragmentActivity.onNewIntent Fragment.onResume "+
                 "ValueAnimatorUtil.resetDurationScale MainActivity$onCreate$1.<init> "+
                 "r5/a.a i5/a.f i5/a.e TeaTracker.setEnter_from c9/e.<init> c/d.m TeaTracker.onEvent Platform.unbindLocal Platform.bindLocal");
        d.value("SwiftRepo$Companion.getInstance SwiftAdapter.getAdapter",vm);
        d.stub("Platform.supportsUi",a->Platform.supportsUi((int)a[0]));
        d.stub("Platform.homeVersion",a->Platform.homeVersion());
        // Native library returns -2 for the non-PICO controller (also checked
        // by native/swift_verify.py). Do not treat it as a firmware update.
        d.value("NativeLib.GetControllerProtocolType",-2);
        d.follow("ControllerUpgradeManager.checkControllerState$default ControllerUpgradeManager.checkControllerState Utils.launchV1Home");
        d.stub("Utils.tryStartPrefixPage",a->prefix);
        d.value("Utils.app",t.app);
        d.global("Utils.SWIFT_V1_ACTIVITY",new ComponentName(tracker,tracker+".MainV1Activity"));
        d.ordered("Utils.<clinit>",tracker+"/.MainV1Activity","Utils.SWIFT_V1_ACTIVITY");
        d.stub("Platform.dkEntryResumed",a->{ Platform.dkEntryResumed(a[0]);return null; });
        d.value("Fragment.getContext Fragment.getActivity View.getContext",t.tracker);
        d.stub("Fragment.isVisible",a->f.visible);
        d.value("SwiftStateManager.isBluetoothEnable",true);
        d.value("SwiftApplication$Companion.is24G ConnectFragment.isTopAppSupported Game.isStoreSupportSwiftGameList",false);
        d.value("com/pvr/swift/util/Utils.getMainDisplayTopApp","");
        d.stub("TeaTracker.getEnter_from",a->caller);
        d.value("Game.getPICO_STREAM_ASSISTANT","com.picovr.picostreamassistant");
        d.stub("u9/k.m",a->java.util.Objects.equals(a[0],a[1]));
        d.stub("Platform.dkCalibrationTarget",a->Platform.dkCalibrationTarget(!zero(a[0])));
        d.value("android/support/v4/media/a.a android/support/v4/media/e.a",new StringBuilder());
        d.ignore("ConnectFragment.setUpSpeedUpTips Button.setText swift/fragment/g.<init> o8/e.<init> Activity.runOnUiThread");
        d.set(f,"ConnectFragment.swiftStyle",0);
        d.set(f,"ConnectFragment.mCalibrateButton",f.button);
        d.set(f,"ConnectFragment.mCalibrateManager",null);
        d.set(f,"ConnectFragment.mView",root);
        d.set(f,"ConnectFragment.mDialog",null);
        d.set(f,"ConnectFragment.shouldShowErrorDialog",false);
        d.set(f,"ConnectFragment.dialog",null);
        d.follow("ConnectFragment.setUpSwiftStyle swift/fragment/d.<init> ConnectFragment.y "+
                 "ConnectFragment.setUpSwiftStyle$lambda-42 ConnectFragment.setUpCalibrate$default "+
                 "ConnectFragment.setUpCalibrate ConnectFragment.needShowDialog CalibrateManager.startCalibrate");
        d.value("CalibrateManager.getNeedRelaunch",false);
        d.value("CalibrateManager.getMDialog",t.manager.dialog);
        d.stub("Dialog.isShowing",a->t.manager.dialog.isShowing());
        d.value("ConnectFragment.getMSwiftViewModel SwiftViewModel.getTrackerLiveData "+
                "SwiftViewModel.getRepository SwiftRepository.getTrackerLiveDate",vm);
        d.stub("LiveData.d",a->{
            if (!loaded) return null;
            var list=new CopyOnWriteArrayList<Object>();
            for (int id:t.p.streamIds()) {
                Object peripheral=new Object();
                d.set(peripheral,"PeripheralDevice.d","fixture");
                list.add(peripheral);
            }
            return list;
        });
        d.value("PeripheralDevice.w",2);
        d.stub("McuUpgradeManager.<init>",a->{
            d.set(a[0],"McuUpgradeManager.mSwiftRepository",vm);
            d.set(a[0],"McuUpgradeManager.mUpgradeList",new ConcurrentHashMap<>());
            return null;
        });
        d.value("McuUpgradeManager.getUpgradeBinPath",null);
        d.follow("McuUpgradeManager.checkIsNeedUpgrade");
        d.ignore("ConnectFragment$setUpCalibrate$2.<init> ConnectFragment$setUpCalibrate$3.<init> "+
                 "ConnectFragment$setUpCalibrate$4.<init>");
        d.stub("FragmentKt.showToast",a->{ ++missing;return null; });
        d.stub("Platform.startDkCalibration",a->{
            assert d.get(f,"ConnectFragment.mCalibrateManager")==a[0] && (int)a[1]==0;
            assert a[0]==t.manager;
            ++opens;
            Platform.startDkCalibration(a[0],(int)a[1]);
            return null;
        });
        f.missing=()->!zero(d.run("ConnectFragment.needShowDialog",f));
        f.open=card->d.run("ConnectFragment.setUpCalibrate",f,card);
    }
    Intent icon() {
        return new Intent("android.intent.action.MAIN").addCategory("android.intent.category.LAUNCHER")
            .setClassName(tracker,tracker+".MainActivity");
    }
    Intent launch(Intent intent) {
        assert intent.getComponent().getClassName().equals(tracker+".MainActivity");
        Activity main=new Activity();
        main.intent=intent;
        int before=t.app.launches.size();
        d.run("swift/MainActivity.onCreate",main,null);
        assert main.finishing;
        if (prefix) { assert t.app.launches.size()==before; return null; }
        assert t.app.launches.size()==before+1;
        Intent next=t.app.launches.get(before);
        assert next.getComponent().getClassName().equals(tracker+".MainV1Activity");
        assert next!=intent && (next.flags&0x10000000)!=0;
        return next;
    }
    void home(Intent intent) {
        Intent next=launch(intent);
        if (t.tracker.intent==null) t.tracker.intent=next;
        else d.run("MainV1Activity.onNewIntent",t.tracker,next);
        assert t.tracker.intent==next;
        caller=next.getStringExtra("enter_flag");
        t.lifecycle.onActivityResumed(t.tracker);
        resume();
    }
    void resume() {
        f.visible=true;
        d.run("ConnectFragment.onResume",f);
        Handler.drain();
    }
    void bindButton() {
        d.run("ConnectFragment.onStart$lambda-5",f);
        assert (int)d.get(f,"ConnectFragment.swiftStyle")==1;
        d.run("ConnectFragment.setUpSwiftStyle",f);
        assert f.button.click!=null;
    }
}
