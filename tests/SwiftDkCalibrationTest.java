import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.jf.dexlib2.*;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.*;

/** Compare stock V1 result handlers with their retained signed-APK continuations. */
public final class SwiftDkCalibrationTest {
    private static ClassDef manager(DexFile dex) {
        for (ClassDef cls:dex.getClasses()) if (cls.getType().equals("Lcom/pvr/swift/util/CalibrateManager;")) return cls;
        throw new AssertionError("missing manager");
    }
    private static Method method(ClassDef cls,String name) {
        for (Method m:cls.getMethods()) if (m.getName().equals(name)) return m;
        throw new AssertionError(name);
    }
    private static List<String> flow(Method method) {
        List<String> rows=new ArrayList<>();
        MethodImplementation code=method.getImplementation();
        rows.add("registers="+code.getRegisterCount());
        assert code.getTryBlocks().isEmpty();
        for (Instruction i:code.getInstructions()) {
            String row=i.getOpcode().toString();
            if (i instanceof FiveRegisterInstruction r) row+=":"+r.getRegisterCount()+","+r.getRegisterC()+","+
                r.getRegisterD()+","+r.getRegisterE()+","+r.getRegisterF()+","+r.getRegisterG();
            else if (i instanceof RegisterRangeInstruction r) row+=":"+r.getStartRegister()+","+r.getRegisterCount();
            else if (i instanceof ThreeRegisterInstruction r) row+=":"+r.getRegisterA()+","+r.getRegisterB()+","+r.getRegisterC();
            else if (i instanceof TwoRegisterInstruction r) row+=":"+r.getRegisterA()+","+r.getRegisterB();
            else if (i instanceof OneRegisterInstruction r) row+=":"+r.getRegisterA();
            if (i instanceof WideLiteralInstruction r) row+=" literal="+r.getWideLiteral();
            if (i instanceof ReferenceInstruction r) row+=" reference="+r.getReference();
            if (i instanceof OffsetInstruction r) row+=" branch="+r.getCodeOffset();
            rows.add(row);
        }
        return rows;
    }
    private static DexBackedDexFile dex(ZipFile file) throws IOException {
        try (InputStream in=new BufferedInputStream(file.getInputStream(file.getEntry("classes.dex")))) {
            return DexBackedDexFile.fromInputStream(Opcodes.forApi(29),in);
        }
    }
    public static void main(String[] args) throws Exception {
        try (ZipFile original=new ZipFile(args[0]);ZipFile output=new ZipFile(args[1])) {
            ClassDef stock=manager(dex(original)),port=manager(dex(output));
            Map<String,String> names=Map.of("initCalibrateCardStand$lambda-11","qph$standResult",
                "initCalibrateCardSquat$lambda-16","qph$squatResult",
                "initCalibrateCardDynamic$lambda-22","qph$dynamicResult");
            for (var entry:names.entrySet()) {
                Method before=method(stock,entry.getKey()),after=method(port,entry.getValue());
                assert before.getParameterTypes().equals(after.getParameterTypes());
                assert before.getAccessFlags()==after.getAccessFlags();
                assert flow(before).equals(flow(after)) : entry;
                Method wrapper=method(port,entry.getKey());
                List<String> call=flow(wrapper);
                assert call.stream().filter(s->s.startsWith("INVOKE_STATIC") || s.startsWith("invoke-static")).count()==1;
                assert call.stream().anyMatch(s->s.contains("Ldev/qph/swift/Platform;->completeDkCalibration(Ljava/lang/String;[Ljava/lang/Object;)V"));
            }
            assert flow(method(stock,"initCalibrateCardStand$lambda-12")).equals(flow(method(port,"qph$standStart")));
            assert flow(method(stock,"initCalibrateCardStand")).equals(flow(method(port,"qph$standCard")));
            assert flow(method(port,"showCalibrateDialog")).stream().anyMatch(s->s.contains("Platform;->showDkCalibrationDialog"));
            assert flow(method(port,"showCalibrateDialog")).stream().noneMatch(s->s.contains("Landroid/app/Dialog;->show()V"));
        }
        System.out.println("PASS signed APK: 3 original V1 result handlers retain every opcode, register, literal, reference and branch; wrappers only defer completion");
    }
}
