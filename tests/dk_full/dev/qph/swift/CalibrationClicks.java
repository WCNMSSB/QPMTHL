package dev.qph.swift;

import android.app.Dialog;
import android.os.*;
import android.view.View;
import android.widget.TextView;
import com.pvr.swift.util.CalibrateManager;
import java.util.*;
import static dev.qph.swift.DexReplay.zero;
import static dev.qph.swift.OperationTest.click;

/** Follow the original Manager through the signed buttons, Handler callbacks,
 * state manager, Android Binder proxy, result parsing and preview request. */
final class CalibrationClicks {
    final DexReplay d;
    final OperationTest t;
    final CalibrateManager m;
    final CalibrationLayout layout;
    final CalibrationLayout[] cards;
    final TextView[] buttons, guides;
    private final Object fixture=new Object();
    private final Handler main=new Handler();
    private final Map<Object,Runnable> tasks=new IdentityHashMap<>();
    private final long[] durations={0,3000,3000,4000};
    boolean first;
    int stage,starts,done,mask=-1,finishes,dismissed,avatars,delays;
    int samples;
    long startNs;
    CalibrationClicks(OperationTest t,CalibrationLayout root) {
        this.t=t;
        m=t.manager;
        d=t.ui.d;
        layout=root;
        cards=new CalibrationLayout[]{root.card(0x7f090084),root.card(0x7f090091),
            root.card(0x7f090088),root.card(0x7f09007d)};
        buttons=new TextView[4];
        guides=new TextView[4];
        for (int i=0;i<4;++i) {
            buttons[i]=(TextView)cards[i].findViewById(new int[]{0x7f090081,0x7f090093,0x7f09008a,0x7f09007f}[i]);
            assert layout.types.get(buttons[i]).equals("Button") && !layout.visible(cards[i]);
            if (i>0) guides[i]=(TextView)cards[i].findViewById(new int[]{0,0x7f09008c,0x7f090086,0x7f09007b}[i]);
        }
        // First use shows the stock intro. The two Connect cases have already
        // accepted it. No choice is written back to the actual application.
        first=t.window;
        settings();
        binding();
        platform();
        ui();
    }
    void press(int index) {
        assert m.dialog.isShowing() && layout.visible(cards[index]) && layout.visible(buttons[index]);
        for (int i=0;i<4;i++) assert layout.visible(cards[i])==(i==index);
        click(buttons[index]);
    }
    private void settings() {
        Object settings=new Object();
        d.ignore("CalibrateManager$Companion.<init> h5/a.c");
        d.value("h5/a.d",false);
        d.value("e5/c.c",settings);
        d.set(settings,"CalibrateSettings$$Impl.mExposedManager",fixture);
        d.set(settings,"CalibrateSettings$$Impl.mStorage",null);
        for (int i=1;i<=3;i++) {
            String name="getStep"+i;
            d.stub("CalibrateSettings."+name,a->d.run("CalibrateSettings$$Impl."+name,a));
        }
        d.run("CalibrateManager.<clinit>");
        for (int i=1;i<=3;i++) assert (long)d.constant("CalibrateManager.TIME_CALIBRATE_STEP_"+i)==durations[i];
        d.stub("SwiftStateManager.isFirstCalibrate",a->first);
        d.stub("SwiftStateManager.setFirstCalibrate",a->{ first=!zero(a[1]);return null; });
        d.value("SwiftStateManager.hasSuccessCalibrated",0);
        d.value("CheckBox.isChecked",true);
        d.value("FitDataContract.isFitnessSupported HeightFeature.shouldShowFirstHeightConfirmDialog",false);
    }
    private void binding() {
        Object vm=t.ui.vm, repo=new Object(), source=new Object(), adapter=new Object(), proxy=new Object();
        d.set(vm,"SwiftViewModel.mSwiftRepository",repo);
        d.set(repo,"SwiftRepository.mSwiftDataSource",source);
        d.follow("SwiftViewModel.setCalibImuDataNotifyState SwiftViewModel.setCalibrateState "+
                 "SwiftRepository.setCalibImuDataNotifyState SwiftRepository.setCalibrateState "+
                 "SwiftDataSource.setCalibImuDataNotifyState SwiftDataSource.setCalibrationState");
        String api="com/pvr/btperipheral/api/";
        d.value(api+"c.e",adapter);
        d.ignore(api+"c.b");
        d.set(adapter,api+"c.b",proxy);
        d.set(proxy,api+"a$a$a.a",Platform.service("peripheral_service"));
        for (String name:List.of("H","m")) {
            d.stub(api+"a."+name,a->{
                assert a[0]==proxy;
                return d.run(api+"a$a$a."+name,a);
            });
        }
        d.stub("Parcel.obtain",a->new Parcel(0,null));
        d.stub("Parcel.writeInterfaceToken",a->{ ((Parcel)a[0]).enforceInterface((String)a[1]);return null; });
        d.stub("Parcel.writeInt",a->{ ((Parcel)a[0]).writeInt((int)a[1]);return null; });
        d.stub("Parcel.readInt",a->((Parcel)a[0]).readInt());
        d.ignore("Parcel.readException Parcel.recycle");
        d.stub("IBinder.transact",a->{
            assert a[0]==t.p && zero(a[4]);
            int cmd=(int)a[1];
            Parcel in=(Parcel)a[2],out=(Parcel)a[3];
            try { assert t.p.onTransact(cmd,in,out,0); }
            catch (RemoteException ex) { throw new AssertionError(ex); }
            if (cmd==24) {
                assert in.value==1 && out.value==1;
            } else {
                assert cmd==20;
                if (in.value!=0) {
                    stage=in.value;
                    assert m.dialog.isShowing() && stage>=1 && stage<=3 && out.value==0;
                    startNs=System.nanoTime();
                    ++starts;
                } else if (finishes==0) {
                    mask=out.value;
                    done=stage;
                } else assert out.value==-1;
            }
            return true;
        });
    }
    private void platform() {
        m.replay=(name,args)->{
            if (name.equals("CalibrateManager.showCalibrateDialog$lambda-2")) ++dismissed;
            return d.run(name,args);
        };
        d.constructors.put("CalibrateManager",()->m);
        d.set(m,"CalibrateManager.mFinishFlag",false);
        d.set(m,"CalibrateManager.retryCounts",0);
        d.set(m,"CalibrateManager.mMovieView",null);
        d.set(m,"CalibrateManager.mCalibrateRunnable",null);
        d.set(m,"CalibrateManager.soundPool",null);
        d.stub("CalibrateManager.setFinished",a->{
            d.run("CalibrateManager.setFinished",a);
            m.finished(!zero(d.get(m,"CalibrateManager.mFinishFlag")));
            return null;
        });
        d.stub("Platform.showDkCalibrationDialog",a->{
            assert a[0]==m && a[1]==m.dialog;
            Platform.showDkCalibrationDialog(a[0],(Dialog)a[1]);return null;
        });
        d.stub("Platform.prepareDkCalibrationCard",a->{ Platform.prepareDkCalibrationCard(a[0],!zero(a[1]));return null; });
        d.stub("Platform.prepareDkCalibration",a->{ Platform.prepareDkCalibration((String)a[0],(Object[])a[1]);return null; });
        d.stub("Platform.completeDkCalibration",a->{
            Object[] values=(Object[])a[1];
            assert values[0]==m && values[3]==guides[stage] && values[4]==buttons[stage];
            assert System.nanoTime()-startNs>=(durations[stage]-30)*1000000L;
            samples=t.p.calibrationSamples(stage);
            Platform.completeDkCalibration((String)a[0],values);
            return null;
        });
        d.stub("Platform.finishDkCalibration",a->{ ++finishes;Platform.finishDkCalibration(a[0]);return null; });
        d.stub("Platform.dismissDkCalibrationDialog",a->{ Platform.dismissDkCalibrationDialog(a[0]);return null; });
        d.stub("androidx/appcompat/app/n.dismiss",a->{ ((Dialog)a[0]).dismiss();return null; });
        d.stub("Handler.postDelayed",a->{
            long delay=(long)a[2];
            String name=((DexReplay.Item)a[1]).name();
            if (name.equals("swift/util/i")) {
                assert delay==800 && mask==0;
                ++delays;
            } else if (name.equals("swift/util/h")) {
                assert delay==durations[(int)d.get(m,"CalibrateManager.type")];
            } else assert delay==0 && name.equals("androidx/activity/c");
            Runnable task=()->d.run(name+".run",a[1]);
            tasks.put(a[1],task);
            return main.postDelayed(task,delay);
        });
        d.stub("Handler.removeCallbacks",a->{ main.removeCallbacks(tasks.remove(a[1]));return null; });
        d.set(t.fragment,"ConnectFragment.startForResult",fixture);
        d.global("swift/fragment/e.d",new DexReplay.Item("swift/fragment/e"));
        d.stub("Intent.getComponent",a->d.intent(a[0]).getComponent());
        d.stub("ComponentName.flattenToString",a->a[0].toString());
        d.stub("androidx/activity/result/b.a",a->{
            assert a[0]==fixture && t.pipe.calibrated() && mask==0 && done==3;
            assert "com.pvr.swift.AvatarActivity".equals(d.intent(a[1]).getComponent().getClassName());
            ++avatars;
            return null;
        });
    }
    private void ui() {
        d.follow("CalibrateManager.<init> CalibrateManager.showCalibrateDialog CalibrateManager.showCalibrateCard "+
                "CalibrateManager.setCalibrateCardState CalibrateManager.initCalibrateCard CalibrateManager.type2String "+
                "CalibrateManager.initCalibrateCardSplash CalibrateManager.initCalibrateCardStand "+
                "CalibrateManager.initCalibrateCardSquat CalibrateManager.initCalibrateCardDynamic "+
                "CalibrateManager.showVideo CalibrateManager.closeVideo CalibrateManager.startProgress "+
                "CalibrateManager.parseCalibrateCode CalibrateManager.finishCalibrate$default "+
                "CalibrateManager.finishCalibrate CalibrateManager.isFinished CalibrateManager.dismissCalibrateDialog "+
                "ConnectFragment.launch CalibrateManager.setCalibrateTabState");
        d.follow("swift/util/e.<init> swift/util/f.<init> swift/util/g.<init> swift/util/h.<init> "+
                "swift/util/i.<init> swift/m.<init> androidx/activity/c.<init>");
        for (String s:"a b d e i j k m n o p s t u w x".split(" ")) d.follow("CalibrateManager."+s);
        for (String s:("Splash$lambda-5 Stand$lambda-12 Stand$lambda-11 Stand$lambda-11$lambda-9 "+
                "Stand$lambda-11$lambda-10 Squat$lambda-17 Squat$lambda-16 Squat$lambda-16$lambda-14 "+
                "Squat$lambda-16$lambda-15 Dynamic$lambda-23 Dynamic$lambda-22 Dynamic$lambda-22$lambda-19 "+
                "Dynamic$lambda-22$lambda-20 Dynamic$lambda-22$lambda-21").split(" "))
            d.follow("CalibrateManager.initCalibrateCard"+s);
        d.follow("CalibrateManager.showCalibrateCard$lambda-3 CalibrateManager.showCalibrateDialog$lambda-0");
        d.value("Fragment.requireContext",t.tracker);
        d.value("LayoutInflater.from Context.getMainLooper c9/c.b CalibrateManager.getHeightFeature "+
                "p5/a.g Context.getResources Dialog.getWindow Context.getDrawable",fixture);
        d.value("LayoutInflater.inflate",layout);
        d.value("p5/c.a",m.dialog);
        d.value("FrameLayout.getParent",null);
        d.value("Resources.getDimension",512f);
        d.value("Context.getString CalibrateManager.formatTime","guide");
        d.stub("FrameLayout.findViewById",a->((View)a[0]).findViewById((int)a[1]));
        d.stub("FrameLayout.getVisibility",a->layout.visibility.get(a[0]));
        d.stub("FrameLayout.setVisibility Button.setVisibility TextView.setVisibility ImageView.setVisibility "+
                "ProgressBar.setVisibility",a->layout.visibility.put((View)a[0],(int)a[1]));
        d.stub("TextView.setText",a->{
            TextView view=(TextView)a[0];
            if (a[1] instanceof Integer n) view.setText(n);
            else view.setText((String)a[1]);
            return null;
        });
        d.ignore("i5/a.d i5/a.c Log.e Handler.<init> p5/c.<init> p8/a.<init> HeightFeature.initHeightContent "+
                "CalibrateManager$showCalibrateDialog$2.<init> CalibrateManager$initCalibrateCardStand$1.<init> "+
                "HeightFeature.registerFitHeightReceiver HeightFeature.unregisterFitHeightReceiver "+
                "HeightFeature.onCalibrateOneStart HeightFeature.onCalibrateOneRetry HeightFeature.processCalibrateOneCode "+
                "CalibrateManager.handleDlgStatusChange CalibrateManager.registerDisconnectReceiver "+
                "CalibrateManager.unregisterDisconnectReceiver CalibrateManager.trackCalibrationEnter "+
                "Dialog.setOnDismissListener Window.setDimAmount Window.setLayout Dialog.setCanceledOnTouchOutside");
        d.ignore("AudioAttributes$Builder.<init> SoundPool$Builder.<init> SoundPool.release ImageView.setImageResource "+
                "MovieView.play MovieView.stop MovieView.releaseVideo MovieView.setOnCompleteListener MovieView.setVideoResourceId "+
                "swift/util/b.<init> swift/util/c.<init> swift/util/a.<init> CalibrateManager.playCompleteSound "+
                "CalibrateManager.setTabTextState CalibrateManager.playTabImageAnim ProgressBar.setProgressDrawable "+
                "Button.setBackgroundResource ValueAnimatorUtil.resetDurationScaleIfDisable ValueAnimator.addUpdateListener "+
                "ValueAnimator.start LinkedHashMap.<init> LinkedHashMap.putAll SwiftStateManager.setHasSuccessCalibrated");
        d.value("AudioAttributes$Builder.setLegacyStreamType AudioAttributes$Builder.setContentType AudioAttributes$Builder.build "+
                "SoundPool$Builder.setMaxStreams SoundPool$Builder.setAudioAttributes SoundPool$Builder.build "+
                "com/bumptech/glide/b.d com/bumptech/glide/i.j j2/a.n com/bumptech/glide/h.y "+
                "ValueAnimator.ofInt ValueAnimator.setDuration d9/o.w HeightFeature.getCalibrateFinishTrackParams",fixture);
        d.stub("Long.valueOf",a->a[0]);
        d.value("MovieView.isPlaying",false);
    }
}
