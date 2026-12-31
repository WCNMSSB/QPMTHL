package dev.qph.swift;

import java.io.DataInputStream;
import java.io.DataOutputStream;

/** Synthetic, monotonic clock pairs only. No Bluetooth inputs or stored logs. */
public final class DkClockVectors {
    public static void main(String[] args) throws Exception {
        DataInputStream in = new DataInputStream(System.in);
        DataOutputStream out = new DataOutputStream(System.out);
        int cases = in.readInt();
        if (cases < 1 || cases > 64) throw new IllegalArgumentException();
        for (int k=0; k<cases; ++k) {
            DkClock fit = new DkClock();
            int count = in.readInt();
            if (count<1 || count>200000) throw new IllegalArgumentException();
            for (int i=0; i<count; ++i) out.writeLong(fit.fit(in.readLong(), in.readLong()));
        }
        out.flush();
    }
}
