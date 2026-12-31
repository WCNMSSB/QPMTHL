package dev.qph.swift;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

public final class DkConnectionParametersTest {
    public static final class Stack {
        int[] parameters;
        boolean accepted=true, denied;
        public boolean requestLeConnectionUpdate(int min,int max,int latency,int timeout,int minEvent,int maxEvent) {
            if (denied) throw new SecurityException("denied by platform");
            parameters=new int[]{min,max,latency,timeout,minEvent,maxEvent};
            return accepted;
        }
    }
    public static final class WrongSignature {
        public String requestLeConnectionUpdate(int a,int b,int c,int d,int e,int f) {
            throw new AssertionError("unexpected non-platform method invocation");
        }
    }
    public static void main(String[] args) {
        Stack stack=new Stack();
        AtomicInteger fallback=new AtomicInteger(-1);
        for (int latency:new int[]{0,7,99}) {
            DkConnectionParameters.Result result=DkConnectionParameters.request(stack,latency,
                    priority -> { fallback.set(priority); return true; });
            assert result.exact==DkConnectionParameters.Exact.REQUESTED;
            assert result.priority==DkConnectionParameters.Priority.UNUSED && fallback.get()==-1;
            int interval=latency==99?24:10;
            assert result.interval==interval;
            assert Arrays.equals(stack.parameters,new int[]{interval,interval,0,600,4,8});
        }
        stack.accepted=false;
        DkConnectionParameters.Result rejected=DkConnectionParameters.request(stack,0,
                priority -> { fallback.set(priority); return true; });
        assert rejected.exact==DkConnectionParameters.Exact.REJECTED;
        assert rejected.priority==DkConnectionParameters.Priority.REQUESTED && fallback.get()==1;
        stack.denied=true;
        DkConnectionParameters.Result denied=DkConnectionParameters.request(stack,0,priority -> true);
        assert denied.exact==DkConnectionParameters.Exact.DENIED;
        assert denied.priority==DkConnectionParameters.Priority.REQUESTED;
        DkConnectionParameters.Result absent=DkConnectionParameters.request(new Object(),99,
                priority -> { fallback.set(priority); return true; });
        assert absent.exact==DkConnectionParameters.Exact.UNAVAILABLE;
        assert absent.priority==DkConnectionParameters.Priority.REQUESTED && fallback.get()==0;
        assert DkConnectionParameters.request(new WrongSignature(),7,priority -> false).priority
                ==DkConnectionParameters.Priority.REJECTED;
        assert DkConnectionParameters.request(null,0,priority -> { throw new SecurityException(); }).priority
                ==DkConnectionParameters.Priority.UNAVAILABLE;
        assert DkConnectionParameters.request(null,0,null).priority==DkConnectionParameters.Priority.REJECTED;
        try {
            DkConnectionParameters.request(stack,1,priority -> { throw new AssertionError(); });
            throw new AssertionError("invalid DK mode accepted");
        } catch (IllegalArgumentException expected) {}
        System.out.println("PASS original DK LE parameters, accepted exact request, rejected or absent API, permission rejection and public-priority fallback");
    }
}
