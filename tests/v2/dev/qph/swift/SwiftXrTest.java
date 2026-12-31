package dev.qph.swift;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Handler;
import android.util.Log;
import android.view.View;
import android.widget.Toast;
import com.pvr.swift.sdk.SwiftAdapter;
import com.pvr.swift.utils.SwiftUtils;
import com.pvr.swift.xr.VSTPanel;
import java.io.File;

/** Executes production request, floor button, and preview gating code with no real runtime. */
public final class SwiftXrTest {
    static void requests() {
        CalibrationRequest.Queue requests=new CalibrationRequest.Queue();
        CalibrationRequest normal=new CalibrationRequest(4), business=new CalibrationRequest(7,9);
        assert requests.consume(0,1)==null;
        int first=requests.offer(normal,2);
        assert first!=0 && requests.offer(business,9000)==0;
        assert requests.consume(first+1,123)==null;
        assert requests.consume(first,10001)==normal;
        assert requests.consume(first,10001)==null;
        int second=requests.offer(normal,20000);
        assert requests.consume(second,30000)==null;
        int third=requests.offer(normal,31000);
        int fourth=requests.offer(business,41000);
        assert fourth!=third && requests.consume(third,41001)==null;
        VSTPanel panel=new VSTPanel();
        requests.consume(fourth,41001).show(panel);
        assert panel.overload==2 && panel.mode==7 && panel.avatar==9;
        normal.show(panel);
        assert panel.overload==1 && panel.mode==4;
        CalibrationRequest.Pitch p=new CalibrationRequest.Pitch();
        assert Double.isNaN(p.read(0));
        p.publish(315,900);
        long one=p.generation();
        assert p.fresh(one,1049) && !p.fresh(one,1050);
        assert Double.isNaN(p.read(899)) && p.read(1049)==315 && Double.isNaN(p.read(1050));
        p.publish(Double.NaN,1051);
        assert Double.isNaN(p.read(1052));
        p.publish(300,1053);
        assert !p.fresh(one,1053);
        long recovered=p.generation();
        p.publish(320,1054);
        assert p.fresh(recovered,1055);
        p.publish(320,1204);
        assert !p.fresh(recovered,1204);
        p.publish(Double.POSITIVE_INFINITY,1205);
        assert Double.isNaN(p.read(1205)) && !p.fresh(p.generation(),1205);
        for (String action:new String[]{"pvr.intent.action.swift.vst","pvr.intent.action.swift.vst.tob"}) {
            Intent i=new Intent(action);
            Platform.targetCalibration(i);
            assert i.getComponent().getPackageName().equals("com.pvr.swift");
            assert i.getComponent().getClassName().equals("com.pvr.swift.receiver.SwiftReceiver");
        }
        Intent i=new Intent("pvr.intent.action.swift.vst.on");
        Platform.targetCalibration(i);
        assert i.getComponent()==null;
    }
    static void floor() {
        Activity host=new Activity();
        Platform.adjustFloor(host);
        Intent i=host.launched;
        assert i.getComponent().getPackageName().equals("com.oculus.panelapp.settings");
        assert i.getComponent().getClassName().equals("com.oculus.panelapp.settings.SettingsActivity");
        assert i.getAction().equals("com.oculus.action.SETTINGS") && i.flags==0x10000000;
        assert i.key.equals("uri") && i.value.equals("/boundary?setting=boundary_adjust_floor");
        assert i.category==null && Handler.idle() && host.broadcasts==0;
        Activity old=new Activity() {
            public void startActivity(Intent request) {
                if (request.getComponent()!=null) throw new ActivityNotFoundException();
                super.startActivity(request);
            }
        };
        Platform.adjustFloor(old);
        i=old.launched;
        assert i.getAction().equals("android.settings.SETTINGS");
        assert i.category.equals("com.oculus.intent.category.2D") && i.getPackage().equals("com.oculus.vrshell");
        assert i.key==null && i.flags==0x10000000 && Handler.idle();
        host.refused=true;
        Platform.adjustFloor(host);
        assert !Handler.idle();
        Handler.dispatch();
        assert Toast.last.fallback.toString().contains("地面高度");
    }
    static void preview() {
        Activity host=new Activity();
        View view=new View();
        view.context=host;
        view.attached=false;
        Platform.previewResumed(view);
        assert view.listener!=null && Handler.idle();
        view.attached=true;
        view.listener.onViewAttachedToWindow(view);
        Handler.dispatch(); // No permission. No adapter reads or permission requests from our bridge.
        assert SwiftAdapter.reads==0;
        host.permission=true;
        view.visible=false;
        Handler.dispatch();
        view.visible=true;
        view.inside=false;
        Handler.dispatch();
        view.inside=true;
        host.finishing=true;
        Handler.dispatch();
        host.finishing=false;
        assert SwiftAdapter.reads==0;
        for (int state:new int[]{-1,0,2}) {
            SwiftAdapter.state=state;
            Handler.dispatch();
        }
        assert SwiftAdapter.reads==3 && SwiftUtils.reads==0;
        SwiftAdapter.state=1;
        Handler.dispatch();
        assert SwiftUtils.reads==1 && !Handler.idle();
        view.observer.listener.onWindowFocusChanged(false);
        assert Handler.idle();
        view.observer.listener.onWindowFocusChanged(true);
        assert !Handler.idle();
        view.listener.onViewDetachedFromWindow(view);
        assert Handler.idle() && view.observer.listener==null;
        view.listener.onViewAttachedToWindow(view);
        View other=new View();
        other.context=host;
        Platform.previewResumed(other);
        assert view.observer.listener==null && view.listener==null && other.listener!=null;
        Platform.previewPaused(view);
        assert !Handler.idle();
        SwiftUtils.error=0;
        Log.take();
        Handler.dispatch(); // A real load is now attempted. Host JVM has no Android library.
        assert Log.take().contains("unavailable") && SwiftUtils.reads==2 && Handler.idle();
        Platform.previewPaused(other);
        assert other.listener==null && other.observer.listener==null && host.launched==null;
    }
    public static void main(String[] args) {
        Platform.init(new Application(new File(args[0])));
        requests();
        floor();
        preview();
        System.out.println("PASS Swift calibration requests, expiry, angle lifetime, Quest floor settings and preview lifecycle");
    }
}
