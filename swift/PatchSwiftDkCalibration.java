import java.util.*;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.*;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.*;
import org.jf.dexlib2.immutable.*;
import org.jf.dexlib2.immutable.reference.*;
import static org.jf.dexlib2.Opcode.*;

/** Keep each stock V1 result handler intact behind a nonblocking continuation. */
final class PatchSwiftDkCalibration {
    private static int count,starts,cards,dialogs,closes,flows,entries,targets,lists;
    static Method adapt(Method m) {
        // The original Kotlin null-list branch of needShowDialog() returns
        // false. During a cold launch LiveData can still be empty while
        // Android restores the two bonds. Use the stock "not ready" path.
        if (m.getDefiningClass().equals(PatchSwift.SW+"fragment/ConnectFragment;") &&
                m.getName().equals("needShowDialog") && m.getImplementation()!=null) {
            var code=new MutableMethodImplementation(m.getImplementation());
            var ins=code.getInstructions();
            for (int i=2;i+1<ins.size();++i) {
                if (!(ins.get(i-2) instanceof BuilderInstruction21c type) ||
                        type.getOpcode()!=CHECK_CAST ||
                        !type.getReference().toString().equals("Ljava/util/concurrent/CopyOnWriteArrayList;") ||
                        !(ins.get(i-1) instanceof BuilderInstruction11n zero) ||
                        zero.getOpcode()!=CONST_4 || zero.getNarrowLiteral()!=0 ||
                        !(ins.get(i) instanceof BuilderInstruction21t branch) ||
                        branch.getOpcode()!=IF_EQZ || branch.getRegisterA()!=type.getRegisterA() ||
                        !(ins.get(i+1) instanceof ReferenceInstruction size) ||
                        !size.getReference().toString().endsWith("->size()I")) continue;
                int result=zero.getRegisterA();
                int index=branch.getTarget().getLocation().getIndex();
                if (!(ins.get(index) instanceof BuilderInstruction11x ret) ||
                        ret.getOpcode()!=RETURN || ret.getRegisterA()!=result)
                    throw new IllegalStateException("Unexpected DK null-list target");
                var next=code.newLabelForIndex(i+1);
                code.replaceInstruction(i,new BuilderInstruction21t(IF_NEZ,branch.getRegisterA(),next));
                code.addInstruction(i+1,new BuilderInstruction11n(CONST_4,result,1));
                code.addInstruction(i+2,new BuilderInstruction11x(RETURN,result));
                ++lists;
                break;
            }
            return PatchSwift.with(m,code);
        }

        if (m.getDefiningClass().equals(PatchSwift.SW+"fragment/ConnectFragment;") &&
                m.getImplementation()!=null && (m.getName().equals("onResume") ||
                m.getName().equals("onStart$lambda-5"))) {
            var code=new MutableMethodImplementation(m.getImplementation());
            var insns=code.getInstructions();
            for (int i=0;i+1<insns.size();++i) {
                if (!(insns.get(i) instanceof BuilderInstruction35c call)) continue;
                String ref=call.getReference().toString();
                if (m.getName().equals("onResume") && ref.equals(m.getDefiningClass()+"->setUpSwiftStyle()V")) {
                    code.addInstruction(i+1,PatchSwift.call("dkEntryResumed","V",List.of("Ljava/lang/Object;"),
                            call.getRegisterC()));
                    ++entries;
                    break;
                }
                if (m.getName().equals("onStart$lambda-5") &&
                        ref.equals(m.getDefiningClass()+"->isTopAppSupported(Ljava/lang/String;)Z") &&
                        insns.get(i+1) instanceof BuilderInstruction11x result && result.getOpcode()==MOVE_RESULT) {
                    int reg=result.getRegisterA();
                    code.addInstruction(i+2,PatchSwift.call("dkCalibrationTarget","Z",List.of("Z"),reg));
                    code.addInstruction(i+3,new BuilderInstruction11x(MOVE_RESULT,reg));
                    ++targets;
                    break;
                }
            }
            return PatchSwift.with(m,code);
        }
        String type=PatchSwift.SW+"util/CalibrateManager;";
        if (!m.getDefiningClass().equals(type) || m.getImplementation()==null) return m;
        if (m.getName().equals("showCalibrateDialog")) {
            var code=new MutableMethodImplementation(m.getImplementation());
            for (int i=0;i<code.getInstructions().size();++i) {
                var ins=code.getInstructions().get(i);
                if (ins instanceof BuilderInstruction35c call && call.getReference().toString().equals(
                        "Landroid/app/Dialog;->show()V")) {
                    code.replaceInstruction(i,PatchSwift.call("showDkCalibrationDialog","V",
                        List.of("Ljava/lang/Object;","Landroid/app/Dialog;"),
                        code.getRegisterCount()-1,call.getRegisterC()));
                    ++dialogs;
                }
            }
            return PatchSwift.with(m,code);
        }
        return m;
    }
    static void addMethods(String type,List<Method> methods) {
        if (!type.equals(PatchSwift.SW+"util/CalibrateManager;")) return;
        Map<String,String> names=Map.of(
            "initCalibrateCardStand$lambda-11","qph$standResult",
            "initCalibrateCardSquat$lambda-16","qph$squatResult",
            "initCalibrateCardDynamic$lambda-22","qph$dynamicResult");
        List<Method> originals=new ArrayList<>();
        for (int i=0;i<methods.size();++i) {
            Method m=methods.get(i);
            if (m.getName().equals("startCalibrate") || m.getName().equals("dismissCalibrateDialog")) {
                boolean start=m.getName().equals("startCalibrate");
                if (!m.getParameterTypes().equals(start?List.of("I"):List.of()) ||
                        m.getImplementation()==null || AccessFlags.STATIC.isSet(m.getAccessFlags()))
                    throw new IllegalStateException("Unexpected V1 dialog lifecycle signature");
                originals.add(new ImmutableMethod(type,start?"qph$startFlow":"qph$dismissDialog",m.getParameters(),
                    "V",m.getAccessFlags(),m.getAnnotations(),m.getHiddenApiRestrictions(),m.getImplementation()));
                var code=new MethodImplementationBuilder(start?2:1);
                code.addInstruction(start
                    ? PatchSwift.call("startDkCalibration","V",List.of("Ljava/lang/Object;","I"),0,1)
                    : PatchSwift.call("dismissDkCalibrationDialog","V",List.of("Ljava/lang/Object;"),0));
                code.addInstruction(new BuilderInstruction10x(RETURN_VOID));
                methods.set(i,PatchSwift.with(m,code.getMethodImplementation()));
                if (start) ++flows;
                else ++closes;
                continue;
            }
            if (m.getName().equals("initCalibrateCardStand")) {
                if (!m.getParameterTypes().equals(List.of("Z")) || m.getImplementation()==null ||
                        AccessFlags.STATIC.isSet(m.getAccessFlags()))
                    throw new IllegalStateException("Unexpected standing card signature");
                originals.add(new ImmutableMethod(type,"qph$standCard",m.getParameters(),"V",m.getAccessFlags(),
                    m.getAnnotations(),m.getHiddenApiRestrictions(),m.getImplementation()));
                var code=new MethodImplementationBuilder(2);
                code.addInstruction(PatchSwift.call("prepareDkCalibrationCard","V",List.of("Ljava/lang/Object;","Z"),0,1));
                code.addInstruction(new BuilderInstruction10x(RETURN_VOID));
                methods.set(i,PatchSwift.with(m,code.getMethodImplementation()));
                ++cards;
                continue;
            }
            String resume=names.get(m.getName());
            boolean start=m.getName().equals("initCalibrateCardStand$lambda-12");
            if (start) resume="qph$standStart";
            if (resume==null) continue;
            int parameters=start?4:6;
            if (!m.getReturnType().equals("V") || m.getParameterTypes().size()!=parameters ||
                    !AccessFlags.STATIC.isSet(m.getAccessFlags()) ||
                    !m.getParameterTypes().get(0).equals(type) || m.getImplementation()==null)
                throw new IllegalStateException("Unexpected V1 result signature");
            int results=0;
            for (Instruction ins:m.getImplementation().getInstructions())
                if (ins instanceof ReferenceInstruction r && r.getReference().toString().equals(
                        PatchSwift.SW+"viewmodel/SwiftViewModel;->setCalibrateState(I)I")) ++results;
            if (results!=1) throw new IllegalStateException("Unexpected V1 result call");
            originals.add(new ImmutableMethod(type,resume,m.getParameters(),"V",m.getAccessFlags(),
                m.getAnnotations(),m.getHiddenApiRestrictions(),m.getImplementation()));
            MethodImplementationBuilder code=new MethodImplementationBuilder(parameters+3);
            code.addInstruction(new BuilderInstruction21c(CONST_STRING,0,new ImmutableStringReference(resume)));
            code.addInstruction(new BuilderInstruction11n(CONST_4,2,parameters));
            code.addInstruction(new BuilderInstruction22c(NEW_ARRAY,1,2,
                new ImmutableTypeReference("[Ljava/lang/Object;")));
            for (int n=0;n<parameters;++n) {
                code.addInstruction(new BuilderInstruction11n(CONST_4,2,n));
                code.addInstruction(new BuilderInstruction23x(APUT_OBJECT,n+3,1,2));
            }
            code.addInstruction(PatchSwift.call(start?"prepareDkCalibration":"completeDkCalibration","V",
                List.of(PatchSwift.STR,"[Ljava/lang/Object;"),0,1));
            code.addInstruction(new BuilderInstruction10x(RETURN_VOID));
            methods.set(i,PatchSwift.with(m,code.getMethodImplementation()));
            if (start) ++starts;
            else ++count;
        }
        methods.addAll(originals);
    }
    static void check() {
        if (count!=3 || starts!=1 || cards!=1 || dialogs!=1 || closes!=1 || flows!=1 || entries!=1 || targets!=1 || lists!=1)
            throw new IllegalStateException("Missing V1 calibration continuations");
        System.out.println("Verified V1 original results and standing starts retained with stock dialog lifecycle");
    }
}
