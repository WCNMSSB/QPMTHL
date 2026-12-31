package dev.qph.swift;

import android.bluetooth.BluetoothDevice;

/** Main-looper policy for one user-selected DK. No Bluetooth work is run by the timers here. */
final class DkRecovery {
    private static final int[] RETRY_MS = {1500, 3000, 6000, 12000, 24000, 30000};
    private int retries;
    private boolean automatic;
    private boolean wanted;

    void start() { wanted = true; retries = 0; automatic = false; }
    void stop() { wanted = false; automatic = false; }
    boolean wanted() { return wanted; }
    boolean automatic() { return automatic; }
    int connectionTimeoutMs() {
        // SW097 starts directed advertising after ~1 s and can power off
        // after 180 s. Fit two more direct attempts inside that window.
        if (!automatic) return 20000;
        return retries<=3 ? 12000 : 180000;
    }
    long afterLoss() {
        if (!wanted) return -1;
        // A powered-off DK can return hours later. Let the controller wait for
        // its next advertisement. Also retry direct if the vendor stack drops
        // a background registration. Never grow the backoff or counter forever.
        automatic = !automatic;
        int delay = RETRY_MS[retries];
        if (retries + 1 < RETRY_MS.length) ++retries;
        return delay;
    }

    static final class Bond {
        private final long start;
        private boolean bonding;
        Bond(long now) { start = now; }

        // createBond() can be accepted while getBondState() still returns BOND_NONE.
        // Once BOND_BONDING was observed, a return to NONE is a real cancellation.
        boolean finished(int state, long now) {
            if (state == BluetoothDevice.BOND_BONDED) return true;
            if (state == BluetoothDevice.BOND_BONDING) bonding = true;
            return now - start >= 45000 || (state == BluetoothDevice.BOND_NONE
                    && (bonding || now - start >= 5000));
        }
    }
}
