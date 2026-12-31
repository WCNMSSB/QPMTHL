package dev.qph.swift;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Per-link factory block. Numeric structure alone cannot establish wear calibration. */
final class DkFactory {
    private static final int COUNT=36;
    private DkFactory() {}

    // ARM64 FCVT D,S of the SW097 erased word 0xffffffff. Preserve the
    // payload across the private pipe even on a VM that canonicalizes NaNs.
    static final long EMPTY_WORD=0xffffffffe0000000L;
    static final int OPTIONAL=24;
    static double[] decode(byte[] raw) { return decode(raw,false); }

    // Only a verified C2210/SW097 response can omit the entire third bank.
    // The native library reads the first two banks before checking word 24.
    static double[] decode(byte[] raw, boolean sw097) {
        if (raw==null || raw.length!=COUNT*4) return null;
        ByteBuffer in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        double[] out=new double[COUNT];
        for (int i=0;i<COUNT;i++) {
            int word=in.getInt();
            if (sw097 && i>=OPTIONAL && word==-1) out[i]=Double.longBitsToDouble(EMPTY_WORD);
            else {
                float value=Float.intBitsToFloat(word);
                if (!Float.isFinite(value)) return null;
                out[i]=value;
            }
        }
        return valid(out)?out:null;
    }

    static boolean emptyTail(double[] p) {
        return Double.doubleToRawLongBits(p[OPTIONAL])==EMPTY_WORD;
    }

    static boolean valid(double[] p) {
        if (p==null || p.length!=COUNT) return false;
        boolean shortBlock=emptyTail(p);
        int used=0;
        for (int i=0;i<COUNT;i++) {
            double d=p[i];
            if (shortBlock && i>=OPTIONAL) {
                if (Double.doubleToRawLongBits(d)!=EMPTY_WORD) return false;
            } else {
                if (!Double.isFinite(d) || (double)(float)d!=d) return false;
                if (d!=0) used|=1<<(i/12);
            }
        }
        return shortBlock ? used==3 : used!=0;
    }
}
