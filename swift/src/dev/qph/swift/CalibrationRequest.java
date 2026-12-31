package dev.qph.swift;

import com.pvr.swift.xr.VSTPanel;

/** Original overload and arguments. Never serialize device state or accept it from an Intent. */
final class CalibrationRequest {
    final boolean business;
    final int mode, avatar;

    CalibrationRequest(int enterMode) {
        mode=enterMode;
        avatar=0;
        business=false;
    }
    CalibrationRequest(int failMode,int avatarMode) {
        mode=failMode;
        avatar=avatarMode;
        business=true;
    }
    void show(VSTPanel panel) {
        if (business) panel.showVST(mode,avatar);
        else panel.showVST(mode);
    }

    // Receiver and VR Activity run on the same :service main looper. A stale task,
    // process recreation, double tap or broadcast replay cannot start calibration.
    static final class Queue {
        private int sequence;
        private long expires;
        private CalibrationRequest pending;
        int offer(CalibrationRequest item,long now) {
            if (pending!=null && now<expires) return 0;
            if (++sequence==0) ++sequence;
            pending=item;
            expires=now+10000;
            return sequence;
        }
        CalibrationRequest consume(int id,long now) {
            if (id!=sequence || pending==null) return null;
            CalibrationRequest result=pending;
            pending=null;
            return now<expires ? result : null;
        }
    }

    static final class Pitch {
        private double degrees=Double.NaN;
        private long updated, generation;
        synchronized void publish(double angle,long now) {
            // Reject queued input even if tracking recovers before the UI thread runs.
            if (!Double.isFinite(angle) || !Double.isFinite(read(now))) ++generation;
            degrees=Double.isFinite(angle) ? angle : Double.NaN;
            updated=now;
        }
        synchronized long generation() { return generation; }
        synchronized boolean fresh(long captured,long now) {
            return generation==captured && Double.isFinite(read(now));
        }
        synchronized double read(long now) {
            return now>=updated && now-updated<150 ? degrees : Double.NaN;
        }
    }
}
