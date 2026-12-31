package dev.qph.swift;

import android.os.Messenger;
import android.os.SystemClock;
import dev.qph.connect.BodyFixture;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import static dev.qph.swift.OperationTest.waitUntil;
import static java.lang.Math.*;

/** Display cadence is independent of the Bluetooth cadence. Only evaluate a
 * sample after Server.h has checked it against the stock protobuf receiver.
 * These bounds are fixture checks, not accuracy guarantees for a wearer. */
final class BodyPlayback {
    private static final int DISPLAY=72;
    private boolean travel;
    private static final class Range {
        double lo=Double.POSITIVE_INFINITY, hi=Double.NEGATIVE_INFINITY;
        void add(double value) {
            assert Double.isFinite(value);
            lo=min(lo,value);
            hi=max(hi,value);
        }
        double span() { return hi-lo; }
    }
    private static final class Feet {
        final Range[] lift={new Range(),new Range()}, roll={new Range(),new Range()};
        int count;
        void add(ByteBuffer data) {
            ++count;
            for (int side=0;side<2;side++) {
                int base=(7+side)*240+80;
                lift[side].add(data.getDouble(base+8));
                // Quaternion q and -q denote the same rotation.
                roll[side].add(data.getDouble(base+40)*copySign(1,data.getDouble(base+48)));
            }
        }
        void check(int side,int hz) {
            System.out.printf(Locale.ROOT,"DK %s lift: %d samples, y ranges %.3f/%.3f m, qz ranges %.3f/%.3f%n",
                    side==0?"left":"right",count,lift[0].span(),lift[1].span(),roll[0].span(),roll[1].span());
            assert count>hz*1.5 && lift[side].span()>.055;
            assert lift[side].span()>1.3*lift[1-side].span();
            assert roll[side].span()>.10 && roll[side].span()>1.6*roll[1-side].span();
        }
    }
    private final LegChecks legs=new LegChecks();
    private final Feet left=new Feet(),right=new Feet();
    private final Range h=new Range(), l=new Range(), r=new Range();
    private long begin,last,maxGap;
    private double headError,handError,yawError,combinedError,stillHands,stillHead;
    private double peakHand,peakCombined,peakHead,peakStill,peakYaw;
    private int headCount,handsCount,combinedCount,valid,reads;
    private void observe(ByteBuffer data) {
        if (data==null) return;
        ++reads;
        long stamp=data.getLong(8);
        if (last==stamp) return;
        assert stamp>last;
        if (last!=0) maxGap=max(stamp-last,maxGap);
        last=stamp;
        ++valid;
        for (int k=0;k<24;k++) {
            int base=k*240;
            assert data.getInt(base)==k;
            assert data.getLong(base+8)==stamp && data.getLong(base+72)==stamp;
        }
        double s=(stamp-SystemClock.offset-begin)*1e-9;
        legs.add(s,data,travel);
        if (travel) return;
        if (.45<s && s<4) left.add(data);
        if (5.45<s && s<9) right.add(data);
        if (s<10.5 || s>=26) return;
        boolean hands=s<15,head=s>=15 && s<20;
        double time=s-(hands?10:head?15:20);
        if (time<.50 || time>(s<20?4.5:5.5)) return;
        // Model offsets at rest. The two hands move at different frequencies.
        double y=data.getDouble(15*240+88);
        double qy=data.getDouble(15*240+112)*copySign(1,data.getDouble(15*240+128));
        double ly=data.getDouble(22*240+88), ry=data.getDouble(23*240+88);
        double dy=hands?0:.13*sin(2*time);
        double headDy=abs(y-(1.639+dy));
        double leftDy=abs(ly-(1.303+.15*sin(2*time)));
        double rightDy=abs(ry-(1.302+.10*sin(3*time)));
        double error=leftDy+rightDy;
        peakHead=max(peakHead,headDy);
        if (hands) {
            l.add(ly); r.add(ry);
            handError+=error;
            peakHand=max(peakHand,max(leftDy,rightDy));
            stillHead+=headDy;
            ++handsCount;
        } else {
            if (head) {
                stillHands+=abs(ly-1.303)+abs(ry-1.302);
                peakStill=max(peakStill,max(abs(ly-1.303),abs(ry-1.302)));
                ++headCount;
            } else {
                combinedError+=error;
                peakCombined=max(peakCombined,max(leftDy,rightDy));
                ++combinedCount;
            }
            h.add(y);
            headError+=headDy;
            double angle=abs(qy-sin(.20*sin(1.4*time)));
            yawError+=angle;
            peakYaw=max(peakYaw,angle);
        }
        if (Boolean.getBoolean("qph.measure"))
            System.out.printf(Locale.ROOT,"MEASURE %.6f %.6f %.6f %.6f %.6f%n",s,y,ly,ry,qy);
    }
    void run(OperationTest t) throws Exception {
        begin=t.next;
        travel=t.route.equals("travel");
        final int seconds=travel?40:46;
        long internal=t.worker.observed;
        BodyFixture.beginHistory(begin,travel);
        for (int frame=0;frame<seconds*DISPLAY;frame++) {
            long display=begin+1000000000L*frame/DISPLAY;
            while (t.next<=display) {
                waitUntil(t.next);
                double s=(System.nanoTime()-begin)*1e-9;
                if (travel) t.radio(Leg.travel(s,0),Leg.travel(s,1));
                else if (s>=34 && s<40) {
                    Leg bend=Leg.squat(s-34);
                    t.radio(bend,bend);
                } else if (s>=41) t.radio(Leg.step(s-41,0),Leg.step(s-41,1));
                else t.radio(s<4?Leg.step(s%2,0):Leg.STAND,
                        s>=5 && s<9?Leg.step((s-5)%2+2,1):Leg.STAND);
            }
            waitUntil(display);
            observe(BodyFixture.read());
        }
        System.out.printf(Locale.ROOT,"DK %dHz: %d display polls, %d wire replies, %d distinct poses, max gap %.1f ms%n",
                t.hz,seconds*DISPLAY,reads,valid,maxGap*1e-6);
        int lookups=BodyFixture.endHistory();
        internal=t.worker.observed-internal;
        assert lookups>=6*valid;
        System.out.println("DK historical samples per XR space="+lookups+" internal observations="+internal);
        assert t.hz<=11 ? internal>valid/2 : internal==0;
        assert BodyFixture.reports<=t.worker.bodies && t.worker.bodies<=t.worker.motion+1;
        assert valid>=t.hz*seconds*.55 && reads>valid && reads>=DISPLAY*seconds*.90;
        assert Messenger.delivered[5]>=valid && Messenger.delivered[7]>=valid;
        assert t.window?Messenger.delivered[3]==0:Messenger.delivered[3]>200;
        assert t.starts==t.expectedStarts && t.pipe.calibrated();
        legs.verify(t.hz,travel);
        if (travel) return;
        left.check(0,t.hz);
        right.check(1,t.hz);
        int matches=headCount+combinedCount;
        System.out.printf(Locale.ROOT,"DK %d/%d/%d hands/head/combined, ranges head/left/right %.3f/%.3f/%.3f m%n",
                handsCount,headCount,combinedCount,h.span(),l.span(),r.span());
        System.out.printf(Locale.ROOT,"DK mean errors: head %.4f m, yaw qy %.4f, hands %.4f m, combined hands %.4f m, still head/hands %.4f/%.4f m%n",
                headError/matches,yawError/matches,handError/(2*handsCount),combinedError/(2*combinedCount),
                stillHead/handsCount,stillHands/(2*headCount));
        System.out.printf(Locale.ROOT,"DK peak errors: head %.4f m, yaw qy %.4f, hands %.4f m, combined %.4f m, still hands %.4f m%n",
                peakHead,peakYaw,peakHand,peakCombined,peakStill);
        assert peakHead<.05 && peakYaw<.04 && peakHand<.05 && peakCombined<.05 && peakStill<.05;
        assert matches>t.hz*2.5 && headError/matches<.03 && yawError/matches<.02;
        assert min(handsCount,min(headCount,combinedCount))>t.hz*2;
        assert handError/(2*handsCount)<.03 && combinedError/(2*combinedCount)<.03;
        assert stillHead/handsCount<.03 && stillHands/(2*headCount)<.03;
        assert h.span()>.22 && h.span()<.30 && l.span()>.25 && l.span()<.35 && r.span()>.16 && r.span()<.24;
        System.out.println("DK Messenger="+Arrays.toString(Messenger.delivered));
    }
}
