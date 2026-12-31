package dev.qph.swift;

import java.util.Arrays;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class DkImuTest {
    static byte[] fromHex(String s) {
        byte[] b=new byte[s.length()/2];
        for(int i=0;i<b.length;i++) b[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);
        return b;
    }
    static byte[] first() {return fromHex("ccf5ffffe8030080ff7fffff0000000840cc00000080fffffe0dae");}
    static byte[] second() {return fromHex("cc590000e8030080ff7fffff0000000840cc00000080ffffff0d18");}
    private static void factory() {
        assert DkFactory.decode(null)==null;
        for(int size=0;size<=145;size++) assert DkFactory.decode(new byte[size])==null;
        byte[] raw=new byte[144];
        java.nio.ByteBuffer buf=java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<36;i++) buf.putFloat(i*4,i-17.25f);
        double[] decoded=DkFactory.decode(raw);
        assert decoded.length==36;
        for(int i=0;i<36;i++) {
            assert decoded[i]==i-17.25;
            for(float invalid:new float[]{Float.NaN,Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY}) {
                buf.putFloat(i*4,invalid);
                assert DkFactory.decode(raw)==null;
            }
            buf.putFloat(i*4,i-17.25f);
        }
        Arrays.fill(raw,96,144,(byte)0xff);
        assert DkFactory.decode(raw)==null;
        double[] sw=DkFactory.decode(raw,true);
        assert sw!=null && sw.length==36 && DkFactory.emptyTail(sw);
        ByteBuffer out=ByteBuffer.allocate(288).order(ByteOrder.LITTLE_ENDIAN);
        assert DkSensorInput.writeFactory(out,sw) && !out.hasRemaining();
        for(int i=0;i<36;++i) {
            assert out.getLong(i*8)==(i<24?Double.doubleToRawLongBits(i-17.25):0xffffffffe0000000L);
            int old=buf.getInt(i*4);
            for(int bad:new int[]{0x7fc00000,0x7f800000,0xff800000,i<24?-1:0}) {
                buf.putInt(i*4,bad);
                assert DkFactory.decode(raw,true)==null;
            }
            buf.putInt(i*4,old);
            double before=sw[i];
            sw[i]=i<24?Double.NEGATIVE_INFINITY:Double.NaN;
            out.clear();
            assert !DkSensorInput.writeFactory(out,sw) && out.position()==0;
            sw[i]=before;
        }
        for(int bank=0;bank<2;bank++) {
            byte[] missing=raw.clone();
            Arrays.fill(missing,48*bank,48*(bank+1),(byte)0);
            assert DkFactory.decode(missing,true)==null;
        }
        assert DkFactory.decode(Arrays.copyOf(raw,143),true)==null;
        assert DkFactory.decode(Arrays.copyOf(raw,145),true)==null;
        assert !DkImu.checksumOK(null) && !DkImu.checksumOK(new byte[1]);
        for(String ok:new String[]{"bb120000","bb12015e","bb1202bc","bb1203e2"}) {
            byte[] b=fromHex(ok);
            assert DkImu.checksumOK(b);
            for(int bit=0;bit<32;++bit) {
                b[bit/8]^=1<<(bit%8);
                assert !DkImu.checksumOK(b);
                b[bit/8]^=1<<(bit%8);
            }
        }
        Arrays.fill(raw,(byte)0);
        assert decoded[0]==-17.25 && DkFactory.decode(raw)==null;
    }

    private static void cadence() {
        DkCadence c=new DkCadence(7);
        c.record(254,0,10000000);
        c.record(255,12500000,35000000);
        c.record(0,25000000,35000000);
        c.record(2,50000000,60000000);
        assert c.report().equals("DK spacing latency=7 steps=2 sensorUs=12500 deliveryUs=12500 maxDeliveryUs=25000 burst=1 skipped=1");
        c.record(3,62500000,72500000);
        assert c.report().contains("steps=1 sensorUs=12500 deliveryUs=12500");
        c.record(4,2000000000L,2000000000L);
        c.record(5,2100000000L,1999000000L);
        c.record(6,2000000000L,2100000000L);
        assert c.report().equals("DK spacing latency=7 steps=0 sensorUs=0 deliveryUs=0 maxDeliveryUs=0 burst=0 skipped=3");
        c=new DkCadence(0);
        for(int i=0;i<=400;i++) c.record(i&255,12500000L*i,12500000L*i);
        assert c.report().contains("latency=0 steps=400 sensorUs=12500 deliveryUs=12500 maxDeliveryUs=12500");
    }

    private static void clock() {
        DkClock fit = new DkClock();
        assert fit.fit(-10000,100000000L)==-1;
        assert fit.fit(9999,100000000L)==-1;
        assert fit.fit(10000,0)==-1;
        long first=fit.fit(10000,100000000L);
        assert Math.abs(first-98000000L)<=1;
        assert fit.fit(10000,101000000L)==-1;
        assert fit.fit(20000,99999999L)==-1;
        long next=fit.fit(20000,100000000L);
        assert Math.abs(next-first-10000L)<=1;
        assert fit.fit(0,100000000L)==-1;
        // All incoming samples have the same arrival time. A fit may stall
        // at the 100 us lead bound. It must not run away or go backwards.
        for (int i=3;i<100;i++) {
            long value=fit.fit(10000000L*i,100000000L);
            assert value>=next && value<=100100001;
            next=value;
        }
        DkClockStats stats = new DkClockStats(0);
        DkImu input = new DkImu(1);
        stats.observe(input.accept(first(),100000000L),-1);
        stats.observe(input.accept(second(),101000000L),11);
        assert stats.report().equals("DK fit latency=0 fits=2 invalid=0 stalled=0 ahead=0 maxLagUs=2000 measured=1 delayed=1 maxQueueMs=11");
        assert stats.report().equals("DK fit latency=0 fits=0 invalid=0 stalled=0 ahead=0 maxLagUs=0 measured=0 delayed=0 maxQueueMs=0");
    }

    private static void sensorInput() {
        DkImu decoder=new DkImu(1);
        DkImu.Sample a=decoder.accept(first(),110000000L);
        DkImu.Sample b=decoder.accept(second(),111000000L);
        DkSensorInput writer=new DkSensorInput();
        ByteBuffer dest=ByteBuffer.allocate(2*96).order(ByteOrder.LITTLE_ENDIAN);
        assert !writer.write(dest,0,a);
        assert !writer.write(dest,25,null);
        assert !writer.write(null,25,a);
        assert !writer.write(dest.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN),25,a);
        assert !writer.write(ByteBuffer.allocate(96),25,a);
        assert !writer.write(ByteBuffer.allocate(95).order(ByteOrder.LITTLE_ENDIAN),25,a);
        double valid=a.measurements[9];
        a.measurements[9]=Double.NaN;
        assert !writer.write(dest,25,a);
        a.measurements[9]=valid;
        assert dest.position()==0 && writer.write(dest,25,a);
        assert !writer.write(dest,26,a) && !writer.write(dest,25,b);
        assert dest.position()==96 && writer.write(dest,26,b);
        dest.flip();
        int stamp=25;
        for (DkImu.Sample entry:new DkImu.Sample[]{a,b}) {
            assert dest.getLong()==stamp++ && dest.getLong()==entry.sensorNs;
            for (double m:entry.measurements) assert dest.getDouble()==m;
        }
        dest=ByteBuffer.allocate(288).order(ByteOrder.LITTLE_ENDIAN);
        double[] f=new double[36];
        assert !DkSensorInput.writeFactory(dest,f) && !DkSensorInput.writeFactory(dest,null);
        for(double bad:new double[]{Double.NaN,Double.POSITIVE_INFINITY,Double.MAX_VALUE,0.8}) {
            f[35]=bad;
            assert !DkSensorInput.writeFactory(dest,f) && dest.position()==0;
        }
        f[35]=0.8f;
        assert !DkSensorInput.writeFactory(dest,new double[35]);
        assert DkSensorInput.writeFactory(dest,f) && !dest.hasRemaining();
        assert dest.getDouble(280)==0.8f;
    }

    private static void capture() {
        final long s=3000000000L;
        DkCaptureStats c = new DkCaptureStats(0,0);
        for(int i=0;i<100;i++) c.sample(i*(s/100));
        assert c.report(s-1)==null;
        c.sample(s);
        assert c.report(s).equals("DK capture latency=0 windows=1 min3s=100 max3s=100 atMost100=1");
        c.sample(s-1);
        for(int i=1;i<=100;i++) c.sample(s+i*1000000L);
        assert c.report(s*2).equals("DK capture latency=0 windows=1 min3s=101 max3s=101 atMost100=0");
        assert c.report(s*2)==null;
        for(int i=0;i<120;i++) c.sample(2*s+i*1000000L);
        c.sample(6*s);
        assert c.report(6*s).equals("DK capture latency=0 windows=4 min3s=0 max3s=120 atMost100=3");
        assert c.report(7*s).contains("min3s=1 max3s=1 atMost100=1");
        assert c.report(10000007*s).contains("windows=10000000 min3s=0 max3s=0 atMost100=10000000");
    }

    public static void main(String[] args) {
        capture();
        sensorInput();
        factory();
        cadence();
        clock();
        DkImu d=new DkImu(1);
        assert d.accept(null,0)==null && d.accept(new byte[28],1)==null;
        byte[] a=first();
        for(int i=0;i<27;i++) assert d.accept(Arrays.copyOf(a,i),0)==null;
        for(int i=0;i<216;i++) {
            byte[] bad=a.clone();
            bad[i/8]^=1<<(i%8);
            assert d.accept(bad,0)==null;
        }
        assert new DkImu(2).accept(a,10)==null;
        DkImu.Sample s=d.accept(a,10);
        assert s.sensorNs==0xfffff5L*10000L && s.arrivalNs==10 && s.sequence==254;
        double[] expected={-75,1.065264417860243,-34.90658444444445,
                32767*0.001065264417860243,-0.0047900390625,0,9.81,-3200,0,32767/10.24};
        for(int i=0;i<expected.length;i++)
            assert Math.abs(s.measurements[i]-expected[i])<1e-11 : i+" "+s.measurements[i];
        assert d.accept(a,11)==null;
        assert d.accept(second(),9)==null;
        DkImu.Sample t=d.accept(second(),1000010);
        assert t.sensorNs-s.sensorNs==1000000 && t.sequence==255 && s.sequence==254;
        assert d.accept(a,2000000)==null;
        assert d.accept(fromHex("ccd30b00e8030080ff7fffff0000000840cc00000080ffff010d7a"),3000000)!=null;
        assert d.report().equals("DK sensor accepted=3 format=37 crc=208 idMismatch=0 duplicate=1 late=2 gaps=1");
        d.resetClock();
        assert d.accept(a,4000000)!=null;
        assert d.report().startsWith("DK sensor accepted=1 format=0 crc=0");
        System.out.println("PASS DK sample boundaries, all single-bit errors, identity, wrap, duplicate, reorder, clock reset and scaling");
    }
}
