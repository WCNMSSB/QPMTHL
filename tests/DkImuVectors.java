package dev.qph.swift;
import java.io.DataInputStream;
import java.io.DataOutputStream;

/** Host-only adapter for synthetic vectors from native/dk_input_verify.py. */
public final class DkImuVectors {
    public static void main(String[] args) throws Exception {
        DataInputStream in=new DataInputStream(System.in);
        DataOutputStream out=new DataOutputStream(System.out);
        int count=in.readInt();
        if(count<1 || count>4096) throw new IllegalArgumentException();
        for(int i=0;i<count;i++) {
            int id=in.readUnsignedByte();
            byte[] data=new byte[27];
            in.readFully(data);
            DkImu.Sample s=new DkImu(id).accept(data,1000);
            out.writeBoolean(s!=null);
            if(s!=null) {
                out.writeLong(s.sensorNs);
                out.writeByte(s.sequence);
                for(double d:s.measurements) out.writeDouble(d);
            }
        }
        int blocks=in.readInt();
        if (blocks<1 || blocks>4096) throw new IllegalArgumentException();
        for (int j=0;j<blocks;j++) {
            byte[] raw=new byte[144];
            in.readFully(raw);
            double[] values=DkFactory.decode(raw);
            out.writeBoolean(values!=null);
            if (values!=null) for (double v:values) out.writeDouble(v);
        }
        out.flush();
    }
}
