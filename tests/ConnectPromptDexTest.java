import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.jf.dexlib2.*;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.*;
import org.jf.dexlib2.iface.instruction.formats.Instruction35c;
import org.jf.dexlib2.iface.instruction.formats.ArrayPayload;
import org.jf.dexlib2.iface.reference.*;

/** Check packaged prompt hooks and retain every original instruction around them. */
public final class ConnectPromptDexTest {
    private static final String HELPER="Ldev/qph/connect/PromptWindow;";
    private static final String FIT=HELPER+"->fitPrompt(Landroid/app/Activity;)V";
    private static final String COMPAT="Ldev/qph/connect/QuestCompat;->";
    private static final String CONTROLLER="Lcom/picovr/picostreamassistant/ui/ControllerRemindActivity;";
    private static final String TIPS="Lcom/picoxr/streaming/deviceservice/ui/activity/SwiftCalibratingTipsActivity;";
    private static final String AUTH="Lcom/picoxr/streaming/deviceservice/ui/activity/StreamAuthorityActivity;";

    private static DexBackedDexFile load(ZipFile apk,String name) throws IOException {
        assert apk.getEntry(name)!=null:name;
        try (var stream=new BufferedInputStream(apk.getInputStream(apk.getEntry(name)))) {
            return DexBackedDexFile.fromInputStream(Opcodes.forApi(29),stream);
        }
    }
    private static Method method(DexFile dex,String owner,String name) {
        Method result=null;
        for (ClassDef cls:dex.getClasses()) if (cls.getType().equals(owner))
            for (Method m:cls.getMethods()) if (m.getName().equals(name)) {
                assert result==null:"ambiguous "+owner+"->"+name;
                result=m;
            }
        assert result!=null && result.getImplementation()!=null:owner+"->"+name;
        return result;
    }
    private static String reference(Instruction ins) {
        return ins instanceof ReferenceInstruction r?r.getReference().toString():"";
    }
    private static boolean inserted(Instruction ins) {
        return reference(ins).equals(FIT) || reference(ins).equals(COMPAT+"swiftPrompt()V") ||
                reference(ins).equals(COMPAT+"swiftCancelled()V");
    }
    private static List<Instruction> instructions(Method method) {
        List<Instruction> result=new ArrayList<>();
        method.getImplementation().getInstructions().forEach(result::add);
        return result;
    }
    private static List<String> flow(Method method) {
        MethodImplementation code=method.getImplementation();
        var original=instructions(method);
        var retained=new ArrayList<Instruction>();
        var addresses=new ArrayList<Integer>();
        var positions=new HashMap<Integer,Integer>();
        int address=0;
        for (Instruction ins:original) {
            positions.put(address,retained.size());
            if (!inserted(ins)) { retained.add(ins); addresses.add(address); }
            address+=ins.getCodeUnits();
        }
        positions.put(address,retained.size());
        var rows=new ArrayList<String>();
        rows.add("signature="+method.getParameterTypes()+"/"+method.getReturnType()+"/"+method.getAccessFlags());
        rows.add("registers="+code.getRegisterCount());
        for (int index=0;index<retained.size();index++) {
            Instruction ins=retained.get(index);
            String row=ins.getOpcode().toString();
            if (ins instanceof FiveRegisterInstruction r)
                row+=" regs="+r.getRegisterCount()+","+r.getRegisterC()+","+r.getRegisterD()+","+
                        r.getRegisterE()+","+r.getRegisterF()+","+r.getRegisterG();
            else if (ins instanceof RegisterRangeInstruction r)
                row+=" regs="+r.getStartRegister()+","+r.getRegisterCount();
            else if (ins instanceof ThreeRegisterInstruction r)
                row+=" regs="+r.getRegisterA()+","+r.getRegisterB()+","+r.getRegisterC();
            else if (ins instanceof TwoRegisterInstruction r)
                row+=" regs="+r.getRegisterA()+","+r.getRegisterB();
            else if (ins instanceof OneRegisterInstruction r) row+=" reg="+r.getRegisterA();
            if (ins instanceof WideLiteralInstruction r) row+=" literal="+r.getWideLiteral();
            if (ins instanceof ReferenceInstruction r) row+=" ref="+r.getReference();
            if (ins instanceof DualReferenceInstruction r) row+=" ref2="+r.getReference2();
            if (ins instanceof OffsetInstruction r) {
                Integer destination=positions.get(addresses.get(index)+r.getCodeOffset());
                assert destination!=null:"invalid branch in "+method;
                row+=" branch="+destination;
            }
            // These three pinned onCreate methods contain no payloads. Require
            // that explicitly rather than silently ignoring an added switch.
            assert !(ins instanceof SwitchPayload) && !(ins instanceof ArrayPayload):method;
            rows.add(row);
        }
        for (var block:code.getTryBlocks()) {
            rows.add("try="+positions.get(block.getStartCodeAddress())+","+
                    positions.get(block.getStartCodeAddress()+block.getCodeUnitCount()));
            for (var handler:block.getExceptionHandlers())
                rows.add("catch="+handler.getExceptionType()+","+positions.get(handler.getHandlerCodeAddress()));
        }
        return rows;
    }
    private static void promptHook(DexFile stock,DexFile output,String owner) {
        Method before=method(stock,owner,"onCreate"),after=method(output,owner,"onCreate");
        var code=instructions(after);
        int hooks=0,contents=0;
        for (int index=0;index<code.size();index++) {
            Instruction ins=code.get(index);
            if (reference(ins).equals(FIT)) {
                ++hooks;
                assert ins.getOpcode()==Opcode.INVOKE_STATIC && ins instanceof Instruction35c:owner;
                var call=(Instruction35c)ins;
                // All three nonstatic (Bundle)V methods keep this at register n-2.
                assert call.getRegisterCount()==1 && call.getRegisterC()==
                        after.getImplementation().getRegisterCount()-2:owner;
                assert index>0 && reference(code.get(index-1)).endsWith("->setContentView(I)V"):owner;
            }
            if (reference(ins).endsWith("->setContentView(I)V")) {
                ++contents;
                assert index+1<code.size() && reference(code.get(index+1)).equals(FIT):owner;
            }
        }
        assert hooks==1 && contents==1:owner+" hooks="+hooks+" content="+contents;
        assert flow(before).equals(flow(after)):owner+" original onCreate changed";
    }
    private static Set<String> reachableReferences(Map<String,Method> methods,String entry) {
        var pending=new ArrayDeque<String>();
        var seen=new HashSet<String>();
        var references=new HashSet<String>();
        pending.add(entry);
        while (!pending.isEmpty()) {
            Method method=methods.get(pending.remove());
            if (method==null || method.getImplementation()==null || !seen.add(method.toString())) continue;
            for (Instruction ins:method.getImplementation().getInstructions()) {
                if (!(ins instanceof ReferenceInstruction r)) continue;
                if (ins.getOpcode().name().startsWith("INVOKE_") && r.getReference() instanceof MethodReference call) {
                    references.add(call.toString());
                    if (methods.containsKey(call.toString())) pending.add(call.toString());
                }
                if (ins.getOpcode()==Opcode.NEW_INSTANCE && r.getReference() instanceof TypeReference type &&
                        type.getType().startsWith(HELPER.substring(0,HELPER.length()-1)+"$"))
                    for (Method candidate:methods.values()) if (candidate.getDefiningClass().equals(type.getType()))
                        pending.add(candidate.toString());
            }
        }
        return references;
    }
    private static void helper(DexFile main,DexFile helper) {
        for (ClassDef cls:main.getClasses()) assert !cls.getType().equals(HELPER);
        Method fit=method(helper,HELPER,"fitPrompt");
        assert fit.toString().equals(FIT) && (fit.getAccessFlags()&9)==9:fit;
        var methods=new HashMap<String,Method>();
        for (ClassDef cls:helper.getClasses())
            for (Method m:cls.getMethods()) assert methods.put(m.toString(),m)==null:m;
        Set<String> calls=reachableReferences(methods,FIT);
        for (String required:List.of("->addOnLayoutChangeListener(Landroid/view/View$OnLayoutChangeListener;)V",
                "->setScaleX(F)V","->setScaleY(F)V","->setTranslationX(F)V","->setTranslationY(F)V",
                "->setPivotX(F)V","->setPivotY(F)V"))
            assert calls.stream().anyMatch(s->s.endsWith(required)):"unreachable "+required;
        assert calls.stream().noneMatch(s->s.contains("->setOnClickListener(") || s.contains("->startActivity(")):
                "prompt sizing changed button ownership";
    }
    private static void originalButtons(DexFile stock,DexFile output) {
        for (String owner:List.of(TIPS,AUTH))
            for (String name:List.of("lambda$onCreate$0","lambda$onCreate$1"))
                assert flow(method(stock,owner,name)).equals(flow(method(output,owner,name))):owner+name;
        for (String name:List.of("authorizeStream","denyStream"))
            assert flow(method(stock,AUTH,name)).equals(flow(method(output,AUTH,name))):name;
        var confirm=instructions(method(output,TIPS,"lambda$onCreate$0"));
        assert confirm.stream().anyMatch(i->reference(i).equals(TIPS+"->jumpToSwiftApp()V"));
        var cancel=instructions(method(output,TIPS,"lambda$onCreate$1"));
        assert cancel.stream().anyMatch(i->reference(i).equals("Landroid/app/Activity;->finish()V"));
        assert cancel.stream().noneMatch(i->reference(i).contains("->jumpToSwiftApp(") ||
                reference(i).contains("->openSwift(") || reference(i).equals(FIT));
    }
    public static void main(String[] args) throws IOException {
        assert args.length==1 || args.length==2:"usage: ConnectPromptDexTest output.apk [original.apk]";
        try (var original=new ZipFile(args.length==2?args[1]:"互联_10.6.6.apk");var output=new ZipFile(args[0])) {
            DexFile stock=load(original,"classes.dex"),main=load(output,"classes.dex"),helpers=load(output,"classes2.dex");
            for (String owner:List.of(CONTROLLER,TIPS,AUTH)) promptHook(stock,main,owner);
            originalButtons(stock,main);
            helper(main,helpers);
        }
        System.out.println("PASS signed Connect prompts: three immediate fit hooks, original instructions/registers/branches and confirmation/cancellation retained, packaged helper layout and transforms reachable");
    }
}
