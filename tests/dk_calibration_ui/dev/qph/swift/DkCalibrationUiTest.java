package dev.qph.swift;
import android.os.Handler;
import android.os.SystemClock;
import com.pvr.swift.util.CalibrateManager;
public final class DkCalibrationUiTest {
    private static int callbacks,last;
    public static void consumed() {
        Integer mask=DkCalibrationUi.take();
        assert mask!=null && DkCalibrationUi.take()==null;
        last=mask; ++callbacks;
    }
    public static void show(CalibrateManager manager,android.app.Dialog dialog) { DkCalibrationUi.show(manager,dialog); }
    public static void dismiss(CalibrateManager manager) { DkCalibrationUi.dismiss(manager); }
    private static void progress(int stage,String method,String pose,int needed) {
        Peripheral owner=Platform.owner;
        CalibrateManager manager=new CalibrateManager();
        Object[] args={manager,null,null,manager.guide,null,null};
        String original="保持"+pose;
        String prefix="请继续"+original+"，正在采集数据 ";
        manager.guide.setText(original);
        int requests=owner.requests,received=callbacks;
        owner.stage=stage;
        owner.samples=30;
        DkCalibrationUi.complete(method,args);
        DkCalibrationUi.complete(method,args);
        assert owner.pending==null && Handler.delayed.size()==1;
        assert manager.guide.getText().equals(prefix+"30/"+needed);
        owner.samples=needed-1;
        Handler.delayed.remove().run();
        assert owner.pending==null && manager.guide.getText().equals(prefix+(needed-1)+"/"+needed);
        owner.samples=needed;
        Handler.delayed.remove().run();
        assert owner.requests==requests+1 && Handler.delayed.isEmpty();
        assert manager.guide.getText().equals(original) && callbacks==received;
        owner.reply(128,false);
        Handler.drain();
        assert callbacks==received+1 && last==128 && !DkCalibrationUi.finish();

        // Use the fake clock to verify the entire extension, including its deadline.
        owner.samples=32;
        long start=SystemClock.elapsedRealtime();
        DkCalibrationUi.complete(method,args);
        for (int i=0;i<50;++i) {
            assert owner.pending==null && Handler.delayed.size()==1;
            Handler.delayed.remove().run();
        }
        assert SystemClock.elapsedRealtime()-start==10000;
        assert Handler.delayed.isEmpty() && owner.requests==requests+2;
        owner.reply(-1,false);
        Handler.drain();
        assert callbacks==received+2 && last==128;
        assert manager.guide.getText().equals(owner.calibrationProblem());

        DkCalibrationUi.complete(method,args);
        assert manager.guide.getText().equals(prefix+"32/"+needed);
        DkCalibrationUi.cancel();
        assert manager.guide.getText().equals(owner.calibrationProblem());
        manager.guide.setText(original);
        Handler.delayed.remove().run();
        assert manager.guide.getText().equals(original);
        assert owner.pending==null && Handler.delayed.isEmpty() && owner.requests==requests+2;

        // A low count from a different stage cannot extend this card's countdown.
        owner.stage=3-stage;
        DkCalibrationUi.complete(method,args);
        assert owner.pending!=null && Handler.delayed.isEmpty();
        owner.reply(0,false);
        Handler.drain();
        assert callbacks==received+3 && last==0 && !DkCalibrationUi.finish();
        owner.stage=0;
    }
    public static void main(String[] args) {
        Object[] arguments={new CalibrateManager(),null,null,null,null,null};
        DkCalibrationUi.complete("qph$standResult",arguments);
        assert callbacks==0 && Platform.owner.requests==1;
        DkCalibrationUi.complete("qph$standResult",arguments);
        assert Platform.owner.requests==1;
        Platform.owner.reply(128,false);
        assert callbacks==0;
        Handler.drain(); assert callbacks==1 && last==128;
        DkCalibrationUi.complete("qph$squatResult",arguments);
        DkCalibrationUi.cancel();
        Platform.owner.reply(0,false); Handler.drain(); assert callbacks==1;
        DkCalibrationUi.complete("qph$dynamicResult",arguments);
        Platform.owner.reply(0,true); Handler.drain(); assert callbacks==2 && last==0;
        assert DkCalibrationUi.finish() && !DkCalibrationUi.finish();
        DkCalibrationUi.complete("qph$standResult",arguments);
        ((CalibrateManager)arguments[0]).close();
        Platform.owner.reply(0,false); Handler.drain(); assert callbacks==2;
        assert DkCalibrationUi.take()==null;
        Object[] unavailable={new CalibrateManager(),null,null,null,null,null};
        DkCalibrationUi.complete("qph$standResult",unavailable);
        Platform.owner.reply(-1,false);
        Handler.drain();
        assert callbacks==3 && last==128 && !((CalibrateManager)unavailable[0]).closed();
        assert !DkCalibrationUi.finish();
        DkCalibrationUi.complete("qph$dynamicResult",unavailable);
        Platform.owner.reply(0,true);
        Platform.owner.token=new Object();
        Handler.drain();
        assert callbacks==4 && last==128 && !DkCalibrationUi.finish();
        CalibrateManager manager=new CalibrateManager();
        Object[] start={manager,null,null,null};
        DkCalibrationUi.prepare("qph$standStart",start);
        assert manager.started==0 && !manager.start.enabled && manager.guide.getText().toString().contains("正在检查");
        DkCalibrationUi.prepare("qph$standStart",start);
        assert Platform.owner.preparations==1;
        Platform.owner.prepared.accept(true);
        assert manager.started==0;
        Handler.drain(); assert manager.started==1;
        assert manager.start.enabled && manager.guide.getText().equals("保持站立");
        DkCalibrationUi.prepareCard(manager,false);
        assert manager.cards==1;
        DkCalibrationUi.prepareCard(manager,true);
        assert manager.cards==1;
        Platform.owner.prepared.accept(true);
        Handler.drain(); assert manager.cards==2;
        DkCalibrationUi.prepare("qph$standStart",start);
        Platform.owner.prepared.accept(false);
        Handler.drain();
        assert manager.started==1 && manager.start.enabled && Platform.owner.finishes==1;
        assert manager.guide.getText().equals(Platform.owner.calibrationProblem());
        DkCalibrationUi.prepare("qph$standStart",start);
        DkCalibrationUi.cancel();
        Platform.owner.prepared.accept(true);
        Handler.drain(); assert manager.started==1;
        assert manager.start.enabled && manager.guide.getText().equals("保持站立");

        progress(1,"qph$standResult","站立",101);
        progress(2,"qph$squatResult","下蹲",81);

        CalibrateManager window=new CalibrateManager();
        DkCalibrationUi.start(window,0);
        assert window.flows==1 && window.dialog.shows==1 && DkCalibrationUi.owns(window);
        assert !DkCalibrationActivity.ownsCalibration();
        DkCalibrationUi.start(window,0);
        assert window.flows==1 && window.dialog.shows==1;
        android.widget.TextView retry=new android.widget.TextView();
        android.widget.TextView guide=new android.widget.TextView();
        android.widget.ImageView note=new android.widget.ImageView();
        Object[] later={window,null,note,guide,retry,new Object()};
        DkCalibrationUi.complete("qph$squatResult",later);
        Platform.owner.reply(128,false);
        Handler.drain();
        assert retry.click==null; // normal failure retains the original listener
        Platform.owner.stage=2;
        Platform.owner.samples=30;
        DkCalibrationUi.complete("qph$squatResult",later);
        assert guide.getText().equals("请继续保持下蹲，正在采集数据 30/81");
        assert Platform.owner.pending==null;
        Platform.owner.token=new Object();
        Handler.delayed.remove().run();
        assert Platform.owner.pending!=null && Handler.delayed.isEmpty();
        Platform.owner.reply(0,false);
        Handler.drain();
        assert last==128 && retry.click!=null && guide.getText().toString().contains("站立");
        retry.click.onClick(retry);
        retry.click.onClick(retry);
        assert window.restarts==1 && window.dialog.dismissals==0;
        assert note.image==0x7f0800c2 && window.note.image==0x7f0800c3;
        assert window.start.getText().equals("7f10004a") && guide.getText().equals("7f10003e");
        Platform.owner.stage=1;
        Platform.owner.samples=81;
        DkCalibrationUi.complete("qph$standResult",new Object[]{window,null,null,window.guide,null,null});
        retry.click.onClick(retry);
        assert window.restarts==1 && window.guide.getText().equals("请继续保持站立，正在采集数据 81/101");
        Platform.owner.samples=101;
        Handler.delayed.remove().run();
        Platform.owner.reply(0,false);
        Handler.drain();
        assert last==0 && window.guide.getText().equals("7f10003c") && guide.getText().equals("7f10003e");
        Platform.owner.stage=2;
        Platform.owner.samples=30;
        DkCalibrationUi.complete("qph$dynamicResult",later);
        assert Handler.delayed.isEmpty() && Platform.owner.pending!=null;
        Platform.owner.reply(-1,false);
        Handler.drain();
        assert guide.getText().toString().contains("站立");
        DkCalibrationUi.dismiss(window);
        retry.click.onClick(retry);
        assert window.restarts==1;
        assert window.dialog.dismissals==1 && window.dismissed==1 && window.finishes==1;
        assert DkCalibrationUi.owns(window) && !DkCalibrationActivity.ownsCalibration();
        Handler.drain();
        assert window.dismissed==1 && window.finishes==1;

        CalibrateManager direct=new CalibrateManager();
        DkCalibrationUi.start(direct,0);
        assert direct.dialog.shows==1 && DkCalibrationUi.owns(direct);
        direct.dialog.dismiss();
        Handler.drain();
        assert direct.dismissed==1 && direct.finishes==1 && DkCalibrationUi.owns(direct);

        CalibrateManager refused=new CalibrateManager();
        refused.dialog.refused=true;
        DkCalibrationUi.start(refused,0);
        Handler.drain();
        assert refused.dialog.shows==0 && refused.finishes==1 && refused.dismissed==1;
        assert DkCalibrationUi.owns(refused) && !DkCalibrationActivity.ownsCalibration();
        refused.dialog.refused=false;
        DkCalibrationUi.start(refused,0);
        assert refused.flows==2 && refused.dialog.shows==1 && DkCalibrationUi.owns(refused);
        refused.dialog.dismiss();
        Handler.drain();
        assert refused.dismissed==2 && refused.finishes==2 && DkCalibrationUi.owns(refused);

        System.out.println("PASS DK UI continuation waits for result, returns actual mask once, rejects duplicate/stale/closed dialogs and preserves successful finish");
        System.out.println("PASS DK stand/squat progress: 101/81 thresholds, 10 s limits, cancellation and interrupted squat retry from standing");
        System.out.println("PASS DK V1 calibration stays the stock window: duplicate start ignored, dismiss once, direct dismissal, refused-window cleanup and retry");
    }
}
