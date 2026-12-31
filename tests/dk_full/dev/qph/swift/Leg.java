package dev.qph.swift;

import static java.lang.Math.*;
import java.nio.*;

// Synthetic IMU for the radio fixture only. Each rigid leg has a static
// magnetic field, gravity, angular velocity and a finite lever arm.
final class Leg {
    private final double[] gyro,accel,mag;
    private Leg(double axis,double angle,double omega,double alpha,double lever) {
        double c=cos(angle),s=sin(angle),dy=cos(axis),dz=sin(axis);
        double ax=9.81*c+lever*omega*omega,at=-9.81*s-lever*alpha;
        double mx=-39,my=20,mz=3,mt=my*dy+mz*dz,dm=-mx*s+mt*(c-1);
        gyro=new double[]{0,-omega*dz,omega*dy};
        accel=new double[]{ax,at*dy,at*dz};
        mag=new double[]{mx*c+mt*s,my+dm*dy,mz+dm*dz};
    }
    static final double Q=toRadians(32);
    static final Leg STAND=new Leg(0,0,0,0,0),SQUAT=new Leg(0,Q,0,0,0);
    static Leg bend(double u,int sign) {
        return new Leg(0,Q/2*(1-sign*cos(u)),Q/2*PI*sin(u)*sign,Q/2*PI*PI*cos(u)*sign,-.3);
    }
    static Leg squat(double t) {
        double ramp=min(t,6-t), w=PI/1.5;
        if (ramp>=1.5) return SQUAT;
        return new Leg(0,Q/2*(1-cos(w*ramp)),Q/2*w*sin(w*ramp)*(t<3?1:-1),
                Q/2*w*w*cos(w*ramp),-.09);
    }
    static Leg step(double time,int side) {
        double duration=1.6;
        double u=(time-(.2+2*side))/duration;
        if (u<=0 || u>=1) return STAND;
        double a=toRadians(40),s=sin(u*PI),c=cos(u*PI),w=PI/duration;
        return new Leg(side==0?-PI/2:PI/2,a*s*s*s*s,4*a*w*s*s*s*c,
                4*a*w*w*(3*s*s*c*c-s*s*s*s),.53);
    }
    static Leg walk(double t) { return new Leg(0,.3*sin(2*t),.6*cos(2*t),0,0); }
    static Leg travel(double seconds,int side) {
        if (seconds<2 || seconds>=35) return STAND;
        if (seconds<11) {
            // Symmetric push, flight, landing. Two equal accelerations
            // around a ballistic arc, zero displacement after 600 ms.
            double u=(seconds-2)%3;
            if (u>=.6) return STAND;
            Leg leg=new Leg(0,0,0,0,0);
            leg.accel[0]=(u<.15 || u>=.45)?19.62:0;
            return leg;
        }
        double t=seconds-11,u=(t+side*.55)%1.10;
        if (u>=.65) return STAND;
        double w=PI/.65,a=toRadians(28),s=sin(w*u);
        return new Leg(0,a*s*s,a*w*sin(2*w*u),2*a*w*w*cos(2*w*u),.16);
    }
    static byte[] factory() {
        ByteBuffer b=ByteBuffer.allocate(144).order(ByteOrder.LITTLE_ENDIAN);
        for (int j=0;j<3;++j) for (int i=0;i<3;++i) b.putFloat((j*12+4*i)*4,1);
        return b.array();
    }
    byte[] radio(int id,int seq,long elapsed) {
        long tick=elapsed/10000+(id==1?16700000:300000);
        ByteBuffer b=ByteBuffer.allocate(27).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte)0xcc).putShort((short)tick).put((byte)(tick>>>16));
        for (double v:gyro) b.putShort((short)round(v/.001065264417860243));
        for (double v:accel) b.putShort((short)round(v/.0047900390625));
        b.putShort((short)0);
        for (double v:mag) b.putShort((short)round(v*10.24+32768));
        b.put((byte)seq).put((byte)(id<<3));
        int crc=0;
        for (int j=0;j<26;++j) {
            crc^=b.get(j)&255;
            for (int k=0;k<8;++k) crc=(crc>>>1)^((crc&1)==0?0:0x8c);
        }
        b.put((byte)crc);
        return b.array();
    }
}
