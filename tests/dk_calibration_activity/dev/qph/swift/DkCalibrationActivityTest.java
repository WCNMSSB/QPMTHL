package dev.qph.swift;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class DkCalibrationActivityTest {
    private static int starts,closes,failures;
    private static void field(DkCalibrationActivity activity,String name,boolean value) throws Exception {
        Field field=DkCalibrationActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setBoolean(activity,value);
    }
    private static void call(DkCalibrationActivity activity,String name,Class<?>[] types,Object... args) throws Exception {
        Method method=DkCalibrationActivity.class.getDeclaredMethod(name,types);
        method.setAccessible(true);
        method.invoke(activity,args);
    }
    private static void tracking(DkCalibrationActivity activity,double angle) throws Exception {
        call(activity,"tracking",new Class<?>[]{double.class},angle);
    }
    private static void ready(DkCalibrationActivity activity) throws Exception {
        call(activity,"ready",new Class<?>[0]);
    }
    private static void ended(DkCalibrationActivity activity) throws Exception {
        call(activity,"ended",new Class<?>[]{boolean.class},true);
    }
    private static boolean launch() {
        return DkCalibrationActivity.launch(new View(),()->++starts,()->{
            ++closes;
            // Model the original manager's finish hook calling back into close.
            DkCalibrationActivity.close();
        },()->{
            assert !DkCalibrationActivity.ownsCalibration();
            ++closes;
            ++failures;
        });
    }
    private static DkCalibrationActivity create() throws Exception {
        DkCalibrationActivity activity=new DkCalibrationActivity();
        activity.intent=Platform.application.launched;
        activity.onCreate(null);
        assert activity.finishCalls==0 && activity.content instanceof CalibrationViews;
        // Native rendering is independently tested by SwiftXR and DkHead. Keep
        // its owner live here while driving the real Java lifecycle and callbacks.
        field(activity,"worker",true);
        activity.onResume();
        return activity;
    }
    public static void main(String[] args) throws Exception {
        DkCalibrationActivity arbitrary=new DkCalibrationActivity();
        arbitrary.intent=new Intent().setAction("dev.qph.swift.DK_CALIBRATE")
                .addCategory("com.oculus.intent.category.VR").putExtra("lease",1);
        arbitrary.onCreate(null);
        assert arbitrary.finishCalls==1 && !DkCalibrationActivity.ownsCalibration();
        assert launch() && DkCalibrationActivity.ownsCalibration();
        Intent expired=Platform.application.launched;
        assert !launch();
        Handler.advance(10001);
        assert closes==1 && failures==1 && starts==0 && !DkCalibrationActivity.ownsCalibration();
        DkCalibrationActivity late=new DkCalibrationActivity();
        late.intent=expired;
        late.onCreate(null);
        assert late.finishCalls==1 && closes==1;
        Platform.application.refused=true;
        assert !launch() && !DkCalibrationActivity.ownsCalibration();
        Platform.application.refused=false;

        assert launch();
        DkCalibrationActivity wrong=new DkCalibrationActivity();
        wrong.intent=new Intent().setAction("dev.qph.swift.DK_CALIBRATE")
                .addCategory("com.oculus.intent.category.VR").putExtra("lease",0);
        wrong.onCreate(null);
        assert wrong.finishCalls==1 && DkCalibrationActivity.ownsCalibration();
        DkCalibrationActivity restored=new DkCalibrationActivity();
        restored.intent=Platform.application.launched;
        restored.onCreate(new Bundle());
        assert restored.finishCalls==1;
        DkCalibrationActivity.close();
        assert closes==1 && !DkCalibrationActivity.ownsCalibration();

        assert launch();
        DkCalibrationActivity first=create();
        CalibrationViews firstPanel=(CalibrationViews)first.content;
        assert !DkCalibrationActivity.headReady();
        ready(first);
        Handler.drain();
        assert starts==0 && closes==1 && first.finishCalls==1 && firstPanel.disposals==1;
        first.onPause(); first.onDestroy(); ended(first);
        assert closes==2 && failures==2 && firstPanel.disposals==1 && !DkCalibrationActivity.ownsCalibration();

        assert launch();
        DkCalibrationActivity active=create();
        tracking(active,0);
        assert DkCalibrationActivity.headReady();
        ready(active); ready(active); Handler.drain();
        assert starts==1 && closes==2;
        Handler.advance(151);
        assert !DkCalibrationActivity.headReady();
        tracking(active,1);
        call(active,"pointer",new Class<?>[]{int.class,int.class,float.class,float.class},1,0,.5f,.5f);
        Handler.advance(151);
        CalibrationViews activePanel=(CalibrationViews)active.content;
        assert activePanel.pointers==1 && activePanel.lastAction==3;

        Field queueField=DkCalibrationActivity.class.getDeclaredField("heads");
        queueField.setAccessible(true);
        ThreadPoolExecutor queue=(ThreadPoolExecutor)queueField.get(null);
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),reply=new CountDownLatch(1);
        queue.execute(()->{
            entered.countDown();
            try { assert release.await(5,TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
        });
        assert entered.await(5,TimeUnit.SECONDS);
        AtomicInteger replies=new AtomicInteger();
        DkCalibrationActivity.requestHead(SystemClock.now*1000000,result->{
            assert result==null;
            replies.incrementAndGet();
            reply.countDown();
        });
        DkCalibrationActivity.close();
        assert closes==2 && active.finishCalls==1 && activePanel.disposals==1;
        ended(active);
        assert launch();
        DkCalibrationActivity replacement=create();
        tracking(replacement,2);
        ready(replacement); Handler.drain();
        assert starts==2 && DkCalibrationActivity.headReady();
        release.countDown();
        assert reply.await(5,TimeUnit.SECONDS) && replies.get()==1;
        assert DkCalibrationActivity.headReady();
        replacement.onPause(); replacement.onPause(); replacement.onDestroy();
        assert closes==2 && replacement.finishCalls==1;
        ended(replacement);
        assert closes==3 && failures==2 && !DkCalibrationActivity.ownsCalibration();

        CalibrationViews.failUpdate=true;
        assert launch();
        DkCalibrationActivity failed=new DkCalibrationActivity();
        failed.intent=Platform.application.launched;
        failed.onCreate(null);
        CalibrationViews.failUpdate=false;
        assert failed.finishCalls==1 && closes==4 && failures==3 && !DkCalibrationActivity.ownsCalibration();
        Handler.advance(10001);
        assert starts==2 && closes==4;
        assert launch();
        DkCalibrationActivity nativeFailure=create();
        tracking(nativeFailure,3);
        ready(nativeFailure); Handler.drain();
        call(nativeFailure,"ended",new Class<?>[]{boolean.class},false);
        assert starts==3 && closes==5 && failures==4 && !DkCalibrationActivity.ownsCalibration();
        nativeFailure.onPause(); nativeFailure.onDestroy();
        assert closes==5;
        assert launch();
        DkCalibrationActivity pausedBeforeFrame=create();
        pausedBeforeFrame.onPause();
        assert closes==5 && DkCalibrationActivity.ownsCalibration();
        ended(pausedBeforeFrame);
        assert closes==6 && failures==5 && !DkCalibrationActivity.ownsCalibration();
        assert launch();
        DkCalibrationActivity destroyedBeforeResume=new DkCalibrationActivity();
        destroyedBeforeResume.intent=Platform.application.launched;
        destroyedBeforeResume.onCreate(null);
        destroyedBeforeResume.onDestroy();
        assert closes==7 && failures==6 && !DkCalibrationActivity.ownsCalibration();
        assert launch();
        DkCalibrationActivity backBeforeFrame=create();
        backBeforeFrame.onBackPressed();
        backBeforeFrame.onPause();
        ended(backBeforeFrame);
        assert closes==8 && failures==6 && !DkCalibrationActivity.ownsCalibration();
        assert launch();
        DkCalibrationActivity managerClosedBeforeFrame=create();
        DkCalibrationActivity.close();
        managerClosedBeforeFrame.onPause();
        ended(managerClosedBeforeFrame);
        assert closes==8 && failures==6 && !DkCalibrationActivity.ownsCalibration();
        assert launch();
        DkCalibrationActivity exitedBeforeFrame=create();
        ended(exitedBeforeFrame);
        assert closes==9 && failures==7 && !DkCalibrationActivity.ownsCalibration();
        queue.shutdownNow();
        System.out.println("PASS V1 Activity requests, timeout and late launch, recreation rejection, real-pose readiness, one-time cleanup, stale input, pre-frame lifecycle loss and failure recovery after XR release");
    }
}
