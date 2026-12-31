package dev.qph.swift;

/** No adapter access while exercising page navigation on the host. */
final class Peripheral implements android.os.IBinder {
    int lastHome, finishes;
    Peripheral(android.app.Application app) {}
    void homeChanged() { lastHome=Platform.homeVersion(); }
    void finishCalibration(boolean keep) { ++finishes; }
}
