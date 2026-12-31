package dev.qph.swift;

import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import static android.view.MotionEvent.*;

/** Exercise the shipped View/bitmap exchange. Does not emulate Android rendering. */
public final class CalibrationViewsTest {
    private static final class Card extends View {
        private final ArrayList<MotionEvent> received=new ArrayList<>();
        @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
            assert e.source==0x2002 && !e.recycled;
            received.add(e);
            return true;
        }
        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            assert e.source==0x1002 && !e.recycled;
            received.add(e);
            return true;
        }
        void check(int... actions) {
            assert actions.length==received.size();
            long start=0;
            for (int i=0;i<actions.length;i++) {
                MotionEvent e=received.get(i);
                assert e.recycled && e.action==actions[i];
                if (e.action==0) start=e.down;
                if (e.source==0x1002 && start!=0) assert e.down==start;
                assert e.x==w*.25f && e.y==h*.75f;
            }
            received.clear();
        }
    }
    private static void send(CalibrationViews host,int serial,int... actions) {
        for (int action:actions) host.pointer(serial,action,.25f,.75f);
    }
    public static void main(String[] args) {
        CalibrationViews host=new CalibrationViews(new CalibrationActivity());
        Card base=new Card(),popup=new Card(),foot=new Card();
        foot.w=1920; foot.h=1440;
        host.update(base,16);
        host.update(foot,128);
        host.onMeasure(600,800);
        host.onLayout(true,0,0,600,800);
        assert host.getChildCount()==2 && host.pull(0).pixels==null && host.pull(1).pixels==null;
        send(host,1,0,1);
        base.check(); // The panel has not been captured yet.
        host.drawNext();
        CalibrationViews.Frame first=host.pull(0),floor=host.pull(1);
        int serial=first.revision;
        assert first.pixels.width==800 && first.pixels.height==480 && first.pixels.draws==1;
        assert floor.pixels.width==1280 && floor.pixels.height==960;
        assert host.pull(0)==null && host.pull(1)==null;
        host.drawNext();
        host.drawNext();
        assert first.pixels.clears==0 && first.pixels.draws==1;
        assert host.pull(0).pixels!=first.pixels && host.pull(1).pixels!=floor.pixels;
        host.recycle(0,first.pixels);
        host.drawNext();
        assert host.pull(0).pixels==first.pixels && first.pixels.clears==1 && first.pixels.draws==2;
        send(host,serial,7,7,0,2,1);
        base.check(9,7,7,10,0,2,1);
        send(host,serial,0);
        host.update(popup,16);
        base.check(0,3);
        host.drawNext();
        int current=host.pull(0).revision;
        assert current!=serial;
        send(host,serial,0,1);
        send(host,current,1);
        popup.check();
        send(host,current,0);
        host.pointer(current,1,Float.NaN,.5f);
        popup.check(0,3);
        send(host,current,7);
        popup.attached=false;
        host.drawNext();
        popup.check(9,7,10);
        assert host.pull(0).pixels==null;
        host.update(popup,0);
        host.update(foot,0);
        host.drawNext();
        int resumed=host.pull(0).revision;
        assert resumed!=serial && resumed!=current && host.pull(1).pixels==null;
        send(host,serial,0,1);
        send(host,resumed,0);
        assert !host.dispatchTouchEvent(null) && !host.dispatchGenericMotionEvent(null);
        host.dispose();
        host.dispose();
        base.check(0,3);
        foot.check();
        assert host.pending==null && host.getChildCount()==0;
        host.update(base,16);
        send(host,resumed,0,1);
        base.check();
        assert host.pull(0)==null && host.pull(1)==null && host.getChildCount()==0;
        System.out.println("PASS calibration view layers, bitmap ownership, hover, drag, cancellation and stale input");
    }
}
