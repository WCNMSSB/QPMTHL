package dev.qph.swift;

import android.util.Log;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import android.app.Activity;
import android.app.Dialog;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

/** Defer the three stock result handlers until the input owner has replied.
 * Original handler bytecode, error parsing, resources and countdowns stay intact.
 */
final class DkCalibrationUi {
    private static final ThreadLocal<Integer> completed=new ThreadLocal<>();
    private static long generation;
    private static Object pending;
    private static boolean successful;
    private static Object hosted;
    private static Object hostToken;
    private static StandingCard feedback;
    private static Runnable restoreProgress;
    static boolean showing() { return hosted!=null; }
    static boolean owns(Object manager) { return hosted==null || hosted==manager; }
    static void hostDestroyed(android.app.Activity activity) {
        Object manager=hosted;
        if (manager==null) return;
        try {
            Field context=manager.getClass().getDeclaredField("mContext");
            context.setAccessible(true);
            if (context.get(manager)==activity) finishManager(manager);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            finishManager(manager);
        }
    }

    static void cancel() {
        ++generation;
        pending=null;
        successful=false;
        resetFeedback();
    }
    private static void resetFeedback() {
        if (feedback!=null) feedback.restore();
        feedback=null;
        if (restoreProgress!=null) restoreProgress.run();
        restoreProgress=null;
    }
    // PvrSwift 2.0.5 calibrate_stand.xml. The stock manager reuses this
    // card, including the retry listener and translated text.
    private static final class StandingCard {
        final View card;
        final TextView guide;
        final View start;
        final CharSequence original;
        StandingCard(Object manager) throws ReflectiveOperationException {
            Field field=manager.getClass().getDeclaredField("mCalibrateStand");
            field.setAccessible(true);
            card=(View)field.get(manager);
            guide=card.findViewById(0x7f09008c);
            start=card.findViewById(0x7f090093);
            if (guide==null || start==null) throw new IllegalStateException();
            original=guide.getText();
        }
        void show(String text,boolean busy) {
            start.setEnabled(!busy);
            guide.setText(text);
        }
        void restore() {
            start.setEnabled(true);
            guide.setText(original);
        }
    }
    private static void resetStart(View button) {
        ((TextView)button).setText(0x7f10004a);
        button.setBackgroundResource(0x7f080082);
    }
    // A new input process has no earlier calibration stages. The stock squat
    // and dynamic retry buttons repeat only the last stage, so return to the
    // original stand card on transport loss. Keep normal algorithm retries.
    private static void restartOnRetry(Peripheral owner,Object[] args,boolean squat) {
        Object manager=args[0], token=hostToken;
        long ticket=generation;
        ((TextView)args[3]).setText("追踪已中断，请点重试，从站立开始校准");
        ((View)args[4]).setOnClickListener(button->{
            if (hosted!=manager || hostToken!=token || generation!=ticket || pending!=null) return;
            try {
                if (closed(manager)) return;
                cancel();
                owner.finishCalibration(false);
                method(manager,"closeVideo",1).invoke(manager,args[5]);
                resetStart(button);
                if (squat) {
                    ((TextView)args[3]).setText(0x7f10003e);
                    ((ImageView)args[2]).setImageResource(0x7f0800c2);
                }
                StandingCard stand=new StandingCard(manager);
                resetStart(stand.start);
                stand.guide.setText(0x7f10003c);
                ((ImageView)stand.card.findViewById(0x7f090092)).setImageResource(0x7f0800c3);
                method(manager,"showCalibrateCard",1).invoke(manager,1);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                Platform.message("无法恢复站立校准，请重新打开校准窗口");
                finishManager(manager);
            }
        });
    }
    private static void status(String text,boolean busy) {
        if (feedback!=null) feedback.show(text,busy);
        else Platform.message(text);
    }
    private static Activity activity(Object manager) {
        try {
            Field field=manager.getClass().getDeclaredField("mContext");
            field.setAccessible(true);
            Object context=field.get(manager);
            if (context instanceof Activity) return (Activity)context;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            Log.w(Platform.TAG,"DK dialog activity unavailable");
        }
        return null;
    }
    static boolean finish() {
        boolean keep=successful;
        cancel();
        return keep;
    }
    static Integer take() {
        Integer result=completed.get();
        completed.remove();
        return result;
    }
    private static Method method(Object manager,String name,int count) throws ReflectiveOperationException {
        if (manager==null || !manager.getClass().getName().equals("com.pvr.swift.util.CalibrateManager"))
            throw new NoSuchMethodException();
        Method found=null;
        for (Method candidate:manager.getClass().getDeclaredMethods())
            if (candidate.getName().equals(name) && candidate.getParameterTypes().length==count) {
                if (found!=null) throw new NoSuchMethodException();
                found=candidate;
            }
        if (found==null) throw new NoSuchMethodException();
        found.setAccessible(true);
        return found;
    }
    private static boolean closed(Object manager) throws ReflectiveOperationException {
        Field finished=manager.getClass().getDeclaredField("mFinishFlag");
        finished.setAccessible(true);
        return finished.getBoolean(manager);
    }
    private static void finishManager(Object manager) {
        try { method(manager,"finishCalibrate",2).invoke(manager,false,false); }
        catch (ReflectiveOperationException | RuntimeException failure) {
            Log.w(Platform.TAG,"DK calibration cleanup unavailable");
        }
    }
    static void start(Object manager,int card) {
        if (hosted!=null) return;
        cancel();
        try { method(manager,"qph$startFlow",1).invoke(manager,card); }
        catch (ReflectiveOperationException | RuntimeException failure) {
            finishManager(manager);
            Log.w(Platform.TAG,"DK calibration start unavailable");
        }
    }
    static void dismiss(Object manager) {
        try { method(manager,"qph$dismissDialog",0).invoke(manager); }
        catch (ReflectiveOperationException | RuntimeException failure) {
            Log.w(Platform.TAG,"DK calibration window dismissal unavailable");
        } finally { dismissed(manager); }
    }
    static void show(Object manager,Dialog dialog) {
        try {
            if (hosted!=null) return;
            if (dialog==null) throw new IllegalStateException();
            // V1 calibration is the original app-local dialog window. The
            // tracker's CalibrateManager already built it around mCalibrateView
            // and set its original size in showCalibrateDialog. Do not detach
            // the card into a separate VR activity.
            hosted=manager;
            Object token=new Object();
            hostToken=token;
            dialog.setOnDismissListener(ignored->{
                if (hosted==manager && hostToken==token) dismissed(manager);
            });
            dialog.show();
        } catch (RuntimeException failure) {
            Log.w(Platform.TAG,"DK calibration panel unavailable");
            Platform.handler().post(()->finishManager(manager));
        }
    }
    static void dismissed(Object manager) {
        if (hosted!=manager) return;
        hosted=null;
        hostToken=null;
        cancel();
        // Clear ownership before the original continuation can call finish and
        // dismiss again. A queued Dialog listener now observes an expired lease.
        try { method(manager,"showCalibrateDialog$lambda-2",2).invoke(null,manager,null); }
        catch (ReflectiveOperationException | RuntimeException failure) {
            Log.w(Platform.TAG,"DK calibration dismissal unavailable");
        }
    }
    static void prepareCard(Object manager,boolean retry) {
        if (!retry) {
            try { method(manager,"qph$standCard",1).invoke(manager,false); }
            catch (ReflectiveOperationException | RuntimeException failure) {
                Log.w(Platform.TAG,"DK standing card unavailable");
            }
            return;
        }
        prepare("qph$standCard",new Object[]{manager,Boolean.TRUE});
    }
    static void prepare(String name,Object[] arguments) {
        if (arguments==null || arguments.length<2 || pending!=null) return;
        boolean card=name.equals("qph$standCard");
        if ((!card && !name.equals("qph$standStart")) || arguments.length!=(card?2:4)) return;
        Object manager=arguments[0];
        final Method target;
        try {
            target=method(manager,name,card?1:4);
            if (closed(manager)) return;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Platform.message("无法开始校准，请重新打开校准窗口");
            return;
        }
        resetFeedback();
        try { feedback=new StandingCard(manager); }
        catch (ReflectiveOperationException | RuntimeException unavailable) {
            Log.w(Platform.TAG,"DK standing guide unavailable");
        }
        Peripheral owner=Platform.dk();
        if (owner==null) { status("校准服务尚未就绪，请稍后重试",false); return; }
        long ticket=++generation;
        Object token=new Object();
        pending=token;
        Object[] args=arguments.clone();
        status("正在检查追踪器和头显，请保持站立…",true);
        Log.i(Platform.TAG,"DK standing preparation requested");
        owner.prepareCalibration(activity(manager),ready->{
            final Object prepared=owner.calibrationToken();
            Platform.handler().post(()->{
                if (ticket!=generation || pending!=token) return;
                pending=null;
                try {
                    if (closed(manager)) { resetFeedback(); return; }
                    if (!ready || !owner.calibrationCurrent(prepared)) {
                        status(owner.calibrationProblem(),false);
                        owner.finishCalibration(false);
                        return;
                    }
                    resetFeedback();
                    if (card) target.invoke(manager,true);
                    else target.invoke(null,args);
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    owner.finishCalibration(false);
                    Platform.message("无法开始校准，请重新打开校准窗口");
                    Log.w(Platform.TAG,"DK standing start unavailable");
                }
            });
        });
    }
    static void complete(String method,Object[] arguments) {
        if (arguments==null || arguments.length!=6 || arguments[0]==null || pending!=null) return;
        Peripheral owner=Platform.dk();
        if (owner==null) return;
        Object manager=arguments[0];
        final Method target;
        final Field finished;
        try {
            Class<?> type=manager.getClass();
            if (!type.getName().equals("com.pvr.swift.util.CalibrateManager") ||
                    !(method.equals("qph$standResult") || method.equals("qph$squatResult") ||
                      method.equals("qph$dynamicResult"))) return;
            Method found=null;
            for (Method candidate:type.getDeclaredMethods()) if (candidate.getName().equals(method)) {
                if (found!=null || candidate.getParameterTypes().length!=6) return;
                found=candidate;
            }
            if (found==null) return;
            target=found;
            target.setAccessible(true);
            finished=type.getDeclaredField("mFinishFlag");
            finished.setAccessible(true);
            if (finished.getBoolean(manager)) return;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            Log.w(Platform.TAG,"DK calibration UI unavailable");
            return;
        }
        long ticket=generation;
        Object token=new Object();
        pending=token;
        Object[] args=arguments.clone();
        final Object capture=owner.calibrationStageToken();
        Runnable submit=()->owner.completeCalibration(result -> Platform.handler().post(() -> {
            if (ticket!=generation || pending!=token) return;
            pending=null;
            try {
                if (finished.getBoolean(manager)) return;
                DkPipeline.Result actual=owner.calibrationCurrent(capture)
                        ? result : new DkPipeline.Result(-1,false,-1,-1);
                successful=actual.calibrated;
                // The stock parser treats -1 as a command to dismiss the entire
                // dialog. Transport unavailability must enter its retry branch.
                completed.set(actual.mask==-1 ? 128 : actual.mask);
                target.invoke(null,args);
                if (actual.mask==-1 && args[3] instanceof TextView) {
                    if (!method.equals("qph$standResult") && hosted==manager && args[4] instanceof TextView)
                        restartOnRetry(owner,args,method.equals("qph$squatResult"));
                    else ((TextView)args[3]).setText(owner.calibrationProblem());
                }
            } catch (IllegalAccessException | InvocationTargetException | RuntimeException unavailable) {
                Log.w(Platform.TAG,"DK calibration result unavailable");
            } finally { completed.remove(); }
        }));
        int stage=method.equals("qph$standResult") ? 1 : method.equals("qph$squatResult") ? 2 : 3;
        if (stage==3 || !(args[3] instanceof TextView)) {
            submit.run();
            return;
        }
        // The pinned DK library needs a full stable window and a following
        // sample for both static phases. Only the vendor result can pass them.
        int required=stage==1 ? 101 : 81;
        String cue=stage==1 ? "请继续保持站立" : "请继续保持下蹲";
        TextView guide=(TextView)args[3];
        CharSequence original=guide.getText();
        restoreProgress=()->guide.setText(original);
        long deadline=SystemClock.elapsedRealtime()+10000;
        new Runnable() {
            @Override public void run() {
                if (ticket!=generation || pending!=token) return;
                int count=owner.calibrationSamples(stage);
                if (count>0 && count<required && owner.calibrationCurrent(capture) &&
                        SystemClock.elapsedRealtime()<deadline) {
                    guide.setText(cue+"，正在采集数据 "+count+"/"+required);
                    Platform.handler().postDelayed(this,200);
                    return;
                }
                resetFeedback();
                submit.run();
            }
        }.run();
    }
}
