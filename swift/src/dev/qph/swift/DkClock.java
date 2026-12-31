package dev.qph.swift;

/**
 * Fit an unwrapped DK clock to a monotonic local reference. Mirrors the
 * forward-time path of Neo3 b5902 TimeSynchronization, checked by
 * native/dk_clock_verify.py. This is not a headset/XrTime conversion.
 * The GATT reference is a callback timestamp and can include queue delay.
 * One instance per link and acknowledged mode. No packet retention.
 */
final strictfp class DkClock {
    // The original keeps fewer than 360 completed window minima.
    private static final int HISTORY = 359;
    private final double[] minima = new double[HISTORY], times = new double[HISTORY];
    private int head, size, windows, samples;
    private long lastSensor = -1, lastReference = -1;
    private double lastFit, offset, drift, correction, remaining, holdUntil, end, minimum;

    /** Returns -1 for an invalid input, leaving the existing fit untouched. */
    long fit(long sensorNs, long referenceNs) {
        if (sensorNs < 0 || sensorNs % 10000L != 0 || sensorNs <= lastSensor ||
                referenceNs < 2000000L || referenceNs < lastReference) return -1;
        double sensor = (sensorNs / 10000L) * 1e-5;
        double system = referenceNs * 1e-9;
        // Original settings at f8918: 2 ms receive correction, 100 us lead bound.
        double observed = (system - sensor) - 0.002;
        double delta = 0;
        if (lastSensor < 0) {
            offset = minimum = observed;
            end = sensor + 0.25;
        } else {
            delta = sensor - (lastSensor / 10000L) * 1e-5;
            if (delta >= 1.0 || (sensor >= end && samples >= 200)) {
                finish(sensor, observed, delta);
            } else {
                minimum = Math.min(minimum, observed);
                ++samples;
                if (offset - minimum > 0.005) finish(sensor, observed, delta);
            }
        }
        offset += delta * drift;
        if (remaining > 1e-6) {
            double step = Math.min(delta, remaining);
            remaining -= step;
            offset += step * correction;
        }
        lastFit = Math.min(Math.max(offset + sensor, lastFit), system + 0.0001);
        lastSensor = sensorNs;
        lastReference = referenceNs;
        return (long)(lastFit * 1e9);
    }

    private void finish(double sensor, double observed, double delta) {
        double error = minimum - offset;
        double magnitude = Math.abs(error);
        if (magnitude > 0.008 || delta >= 1.0) {
            if (size != 0) {
                double span = times[(head + size - 1) % HISTORY] - times[head];
                holdUntil = sensor + Math.min(span, 60.0);
            }
            offset = delta > 1.0 ? observed : minimum;
            remaining = 0;
            head = size = windows = 0;
        } else {
            if (size != 0 && sensor > holdUntil) {
                double span = sensor - times[head];
                drift = span > 1e-6 ? bounded((minimum - minima[head]) / span) : 0;
            }
            int tail = (head + size) % HISTORY;
            minima[tail] = minimum;
            times[tail] = sensor;
            if (size < HISTORY) ++size;
            else head = (head + 1) % HISTORY;

            if (magnitude < 0.00125) {
                remaining = magnitude > 0.0005 ? 8.0 : 15.0;
                correction = bounded(error / remaining);
            } else {
                if (magnitude > 0.00175) {
                    offset += error + (error > 0 ? -0.00175 : 0.00175);
                    error = minimum - offset;
                }
                correction = bounded(error);
                remaining = 1.0;
            }
        }
        end = sensor + (windows++ > 4 ? 0.5 : 0.25);
        minimum = observed;
        samples = 0;
    }

    private static double bounded(double value) {
        return Math.max(-0.001, Math.min(0.001, value));
    }
}
