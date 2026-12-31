package dev.qph.swift;

import java.nio.ByteBuffer;
import java.util.Locale;
import static java.lang.Math.*;

/** Check the exact joint records that went through Connect, once per IMU
 * timestamp. All limits are regression criteria for these synthetic motions. */
final class LegChecks {
    private static final int[] BONES={1,2,4,5,7,8};
    private final double[][] reference=new double[9][];
    private double maxError;
    private static final class Stance {
        int count;
        final double[][] low={{1e6,1e6,1e6},{1e6,1e6,1e6}};
        final double[][] high={{-1e6,-1e6,-1e6},{-1e6,-1e6,-1e6}};
        double waistLow=1e6,waistHigh=-1e6;
        void add(ByteBuffer data) {
            count++;
            for (int side=0;side<2;++side) {
                // The Windows driver reads 10/11 for positions, 7/8 for rotation.
                int base=(10+side)*240+16;
                for (int k=0;k<3;k++) {
                    double v=data.getDouble(base+8*k);
                    low[side][k]=min(low[side][k],v);
                    high[side][k]=max(high[side][k],v);
                }
            }
            double waist=data.getDouble(24);
            waistLow=min(waist,waistLow); waistHigh=max(waist,waistHigh);
        }
        double span(int side,int axis) { return high[side][axis]-low[side][axis]; }
        double middle(int side,int axis) { return .5*(high[side][axis]+low[side][axis]); }
        void check(String label,double vertical,double horizontal,int hz) {
            double xz=max(hypot(span(0,0),span(0,2)),hypot(span(1,0),span(1,2)));
            System.out.printf(Locale.ROOT,"DK %s: %d poses, feet y=%.4f/%.4f m, max xz diagonal=%.4f m, waist y=%.4f m%n",
                    label,count,span(0,1),span(1,1),xz,waistHigh-waistLow);
            assert count>hz*2 && max(span(0,1),span(1,1))<vertical && xz<horizontal : label;
        }
    }
    private final Stance standing=new Stance(),pressure=new Stance(),turn=new Stance(),squat=new Stance(),
            returned=new Stance(),left=new Stance(),right=new Stance(),landed=new Stance();
    private final Stance[] jumps={new Stance(),new Stance(),new Stance()};
    private final Stance walking=new Stance();

    void add(double t,ByteBuffer p,boolean travel) {
        for (int i:BONES) {
            int a=i*240+16,b=(i+3)*240+16;
            double x=p.getDouble(b)-p.getDouble(a),y=p.getDouble(b+8)-p.getDouble(a+8),
                z=p.getDouble(b+16)-p.getDouble(a+16);
            // Rotate the segment by the inverse parent rotation. Its three
            // rest-frame components must be invariant, not only its length.
            double u=-p.getDouble(a+24),v=-p.getDouble(a+32),w=-p.getDouble(a+40),q=p.getDouble(a+48);
            double cx=2*(v*z-w*y), cy=2*(w*x-u*z), cz=2*(u*y-v*x);
            double[] rest={x+q*cx+v*cz-w*cy,y+q*cy+w*cx-u*cz,z+q*cz+u*cy-v*cx};
            if (reference[i]==null) {
                double len=sqrt(x*x+y*y+z*z);
                assert i<7 ? len>.3 && len<.5 : len>.1 && len<.2;
                reference[i]=rest;
            }
            for (int k=0;k<3;k++)
                maxError=max(maxError,abs(rest[k]-reference[i][k]));
        }
        if (travel) {
            if (.5<t && t<2) standing.add(p);
            if (2<=t && t<11) jumps[(int)((t-2)/3)].add(p);
            if (11<t && t<35) walking.add(p);
            if (37<t && t<40) landed.add(p);
            return;
        }
        if (10.5<t && t<14.5) standing.add(p);
        if (15.5<t && t<25.5) pressure.add(p);
        if (26.3<t && t<27) returned.add(p);
        if (27<t && t<33) turn.add(p);
        if (34<t && t<40.8) squat.add(p);
        if (41<t && t<43) left.add(p);
        if (43<t && t<45) right.add(p);
        if (45.6<t && t<46) landed.add(p);
    }
    void verify(int hz,boolean travel) {
        System.out.printf(Locale.ROOT,"DK max lower-limb rest vector error %.8f m%n",maxError);
        assert maxError<.00001;
        if (travel) {
            assert standing.count>=hz && walking.count>16*hz && landed.count>2*hz;
            for (Stance jump:jumps) {
                System.out.printf(Locale.ROOT,"DK jump feet y=%.4f/%.4f m%n",jump.span(0,1),jump.span(1,1));
                assert jump.count>hz && min(jump.span(0,1),jump.span(1,1))>.13;
            }
            for (int side=0;side<2;side++) {
                double z=standing.middle(side,2)-landed.middle(side,2);
                double dy=abs(landed.middle(side,1)-standing.middle(side,1));
                System.out.printf(Locale.ROOT,"DK travel side %d: advance %.4f m, stop y delta %.4f m, walk y span %.4f m%n",
                        side,z,dy,walking.span(side,1));
                assert abs(z-8.74)<.40 && dy<.085 && walking.span(side,1)<.20;
            }
            return;
        }
        standing.check("hands only",.035,.035,hz);
        pressure.check("overreach",.22,.13,hz);
        turn.check("look down and turn",.055,.045,hz);
        squat.check("synchronized squat",.060,.050,hz);
        assert squat.waistHigh-squat.waistLow>.17 && pressure.waistHigh-pressure.waistLow>.15;
        assert returned.count>=2 && landed.count>=2 && left.count>=hz && right.count>=hz;
        for (int side=0;side<2;side++) {
            Stance action=side==0?left:right;
            double step=action.span(side,0);
            double post=abs(returned.middle(side,1)-standing.middle(side,1));
            double end=abs(landed.middle(side,1)-standing.middle(side,1));
            System.out.printf(Locale.ROOT,"DK side %d: post-stress y delta %.4f, second lift x/y %.4f/%.4f, landing y delta %.4f m%n",
                    side,post,step,action.span(side,1),end);
            assert post<.06 && end<.085 && action.span(side,1)>.04;
            assert step>.15 && step>2*action.span(1-side,0);
        }
    }
}
