package dev.qph.swift;

/** One acknowledged mode on one GATT link. Measure spacing of consecutive
 * validated samples in both clocks. Neither clock is a wall clock, and neither
 * spacing is the internal sampling rate of the silicon or the BLE interval.
 */
final class DkCadence {
    private final int latency;
    private long sensor,arrival,sensorTotal,arrivalTotal,maxArrival;
    private int sequence=-1,steps,skipped,bursts;

    DkCadence(int mode) { latency=mode; }

    void observe(DkImu.Sample sample) {
        record(sample.sequence,sample.sensorNs,sample.arrivalNs);
    }

    void record(int seq,long sensorNs,long arrivalNs) {
        if (sequence!=-1) {
            long ds=sensorNs-sensor, da=arrivalNs-arrival;
            // Do not count sequence gaps, backwards clocks or long stalls as
            // a slow sampling rate. The regular arrival report still includes silence.
            if (((seq-sequence)&255)!=1 || ds<=0 || da<0 || ds>1000000000L || da>1000000000L) {
                skipped++;
            } else {
                sensorTotal+=ds;
                arrivalTotal+=da;
                maxArrival=Math.max(maxArrival,da);
                if (da<1000000L) bursts++;
                steps++;
            }
        }
        sensor=sensorNs;
        arrival=arrivalNs;
        sequence=seq;
    }

    private long meanUs(long sum) {
        return steps==0?0:(sum+steps*500L)/(steps*1000L);
    }

    String report() {
        String result="DK spacing latency="+latency+" steps="+steps+" sensorUs="+meanUs(sensorTotal)
                +" deliveryUs="+meanUs(arrivalTotal)+" maxDeliveryUs="+(maxArrival+500)/1000
                +" burst="+bursts+" skipped="+skipped;
        steps=skipped=bursts=0;
        sensorTotal=arrivalTotal=maxArrival=0;
        return result;
    }
}
