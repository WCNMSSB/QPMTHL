package dev.qph.swift;

import android.bluetooth.BluetoothGatt;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.IntPredicate;

/** Request the connection parameters used by the pinned Neo3 DK service.
 * A successful request does not confirm the negotiated interval or sample rate.
 */
final class DkConnectionParameters {
    enum Exact { REQUESTED, REJECTED, UNAVAILABLE, DENIED }
    enum Priority { UNUSED, REQUESTED, REJECTED, UNAVAILABLE }

    static final class Result {
        final int interval;
        final Exact exact;
        final Priority priority;
        Result(int value,Exact precise,Priority fallback) {
            interval=value; exact=precise; priority=fallback;
        }
        @Override public String toString() {
            return "LE connection request intervalUnits="+interval+" exact="+exact+" priority="+priority;
        }
    }

    private DkConnectionParameters() {}

    static Result request(Object gatt,int latency,IntPredicate priority) {
        final int interval;
        if (latency==0 || latency==7) interval=10;
        else if (latency==99) interval=24;
        else throw new IllegalArgumentException("Unknown DK latency");
        Exact exact=exact(gatt,interval);
        if (exact==Exact.REQUESTED) return new Result(interval,exact,Priority.UNUSED);
        Priority fallback;
        try {
            fallback=priority!=null && priority.test(latency==99
                    ? BluetoothGatt.CONNECTION_PRIORITY_BALANCED : BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    ? Priority.REQUESTED : Priority.REJECTED;
        } catch (RuntimeException | LinkageError unavailable) { fallback=Priority.UNAVAILABLE; }
        return new Result(interval,exact,fallback);
    }

    private static Exact exact(Object target,int interval) {
        if (target==null) return Exact.UNAVAILABLE;
        try {
            // This method is present on some Android Bluetooth stacks. Use normal
            // method lookup and invocation, allowing the platform to enforce its
            // API and permission restrictions. Never change accessibility or VM policy.
            Method method=target.getClass().getMethod("requestLeConnectionUpdate",
                    int.class,int.class,int.class,int.class,int.class,int.class);
            if (method.getReturnType()!=boolean.class) return Exact.UNAVAILABLE;
            // Original service requests 12.5 ms when streaming and 30 ms when off,
            // peripheral latency 0, timeout 6 s and event lengths 2.5–5 ms.
            return Boolean.TRUE.equals(method.invoke(target,interval,interval,0,600,4,8))
                    ? Exact.REQUESTED : Exact.REJECTED;
        } catch (NoSuchMethodException | IllegalAccessException unavailable) {
            return Exact.UNAVAILABLE;
        } catch (SecurityException denied) {
            return Exact.DENIED;
        } catch (InvocationTargetException failure) {
            return failure.getCause() instanceof SecurityException ? Exact.DENIED : Exact.REJECTED;
        } catch (RuntimeException | LinkageError rejected) {
            return Exact.REJECTED;
        }
    }
}
