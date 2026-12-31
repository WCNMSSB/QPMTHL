import java.util.*;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.*;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.reference.*;
import static org.jf.dexlib2.Opcode.*;

/** PvrSwift 2.0.5 V2: connect the existing height reel to the app's private Fit provider. */
final class PatchSwiftFit {
    static final String FRAGMENT="Landroidx/fragment/app/Fragment;", FM="Landroidx/fragment/app/FragmentManager;",
        DIALOG="Landroidx/fragment/app/DialogFragment;", DI="Landroid/content/DialogInterface;",
        VIEW="Landroid/view/View;", STR=PatchSwift.STR, SW=PatchSwift.SW,
        MAIN=SW+"fragment/SwiftMainFragment;", AVATAR=SW+"fragment/SwiftAvatarFragment;",
        PICKER=SW+"help/HeightSettingsFragment;", FIT=SW+"utils/FitDataContract;",
        VM=SW+"data/SwiftVM;", LIVE="Landroidx/lifecycle/s;", INT="Ljava/lang/Integer;",
        OBJ="Ljava/lang/Object;", JNI=SW+"JniFunc;";
    static final String GUIDE="showHeightConfirmDialog$lambda-30$lambda-29$lambda-";
    static int openers, masks, constructors, refreshes;

    private static void expect(boolean ok) {
        if (!ok) throw new IllegalStateException("Unexpected PvrSwift 2.0.5 height UI");
    }
    private static boolean ref(BuilderInstruction ins, String name) {
        return ins instanceof ReferenceInstruction r && r.getReference().toString().equals(name);
    }
    private static BuilderInstruction11x object(int index) {
        return new BuilderInstruction11x(MOVE_RESULT_OBJECT,index);
    }
    private static BuilderInstruction11x value(int index) {
        return new BuilderInstruction11x(MOVE_RESULT,index);
    }
    private static Method finish(Method method, MethodImplementationBuilder body) {
        body.addLabel("done");
        body.addInstruction(new BuilderInstruction10x(RETURN_VOID));
        return PatchSwift.with(method,body.getMethodImplementation());
    }
    // Reuse the original child DialogFragment. Avoid launching an external fitness
    // activity, or showing a second dialog on a double tap or after state was saved.
    private static Method open(Method m, boolean fromGuide) {
        String owner=m.getDefiningClass();
        expect(m.toString().equals(owner+"->"+m.getName()+"("+owner+(fromGuide ? DI+"I" : VIEW)+")V")
                && AccessFlags.STATIC.isSet(m.getAccessFlags()));
        var b=new MethodImplementationBuilder(fromGuide ? 6 : 5); // parent in v3
        if (fromGuide) b.addInstruction(PatchSwift.invoke(INVOKE_INTERFACE,DI,"dismiss","V",List.of(),4));
        for (String check:List.of("isAdded","isStateSaved")) {
            b.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,check,"Z",List.of(),3));
            b.addInstruction(value(0));
            b.addInstruction(new BuilderInstruction21t(check.equals("isAdded") ? IF_EQZ : IF_NEZ,0,b.getLabel("done")));
        }
        b.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,"getChildFragmentManager",FM,List.of(),3));
        b.addInstruction(object(0));
        b.addInstruction(new BuilderInstruction21c(CONST_STRING,1,new ImmutableStringReference("height")));
        b.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,FM,"findFragmentByTag",FRAGMENT,List.of(STR),0,1));
        b.addInstruction(object(2));
        b.addInstruction(new BuilderInstruction21t(IF_NEZ,2,b.getLabel("done")));
        b.addInstruction(new BuilderInstruction21c(NEW_INSTANCE,2,new ImmutableTypeReference(PICKER)));
        b.addInstruction(PatchSwift.invoke(INVOKE_DIRECT,PICKER,"<init>","V",List.of(),2));
        b.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,DIALOG,"showNow","V",List.of(FM,STR),2,0,1));
        openers++;
        return finish(m,b);
    }
    // AndroidX must be able to recreate this dialog after the task is restored.
    // The stock constructor takes a Fragment. Reuse the ViewModel delegate setup
    // with 'this' in v3 and retrieve the parent at show/dismiss time instead.
    static void addConstructor(String cls,List<Method> methods) {
        if (!cls.equals(PICKER)) return;
        Method ctor=methods.stream().filter(m->m.getName().equals("<init>")).findFirst().orElseThrow();
        var b=new MutableMethodImplementation(ctor.getImplementation());
        var ins=b.getInstructions();
        expect(ctor.toString().equals(PICKER+"-><init>("+FRAGMENT+")V")
                && b.getRegisterCount()==4 && ref(ins.get(2),DIALOG+"-><init>()V")
                && ref(ins.get(3),PICKER+"->fragment:"+FRAGMENT));
        b.replaceInstruction(0,new BuilderInstruction12x(MOVE_OBJECT,2,3));
        b.replaceInstruction(1,new BuilderInstruction11n(CONST_4,3,0));
        methods.add(new ImmutableMethod(PICKER,"<init>",List.of(),"V",
                AccessFlags.PUBLIC.getValue()|AccessFlags.CONSTRUCTOR.getValue(),
                Set.of(),Set.of(),b));
        constructors++;
    }
    private static Method mask(Method m,boolean hide) {
        var b=new MethodImplementationBuilder(3);
        b.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,"getParentFragment",FRAGMENT,List.of(),1));
        b.addInstruction(object(0));
        b.addInstruction(new BuilderInstruction21t(IF_EQZ,0,b.getLabel("unattached")));
        b.addInstruction(PatchSwift.invoke(INVOKE_STATIC,SW+"extra/FragmentKt;",hide?"maskHide":"maskShow",
                "V",List.of(FRAGMENT),0));
        b.addLabel("unattached");
        if (hide) b.addInstruction(PatchSwift.invoke(INVOKE_SUPER,DIALOG,"onDismiss","V",List.of(DI),1,2));
        masks++;
        return finish(m,b);
    }
    // Publish on the main thread only after the user's selection has been saved.
    private static List<BuilderInstruction> publish(String owner,int fragment) {
        return List.of(PatchSwift.invoke(INVOKE_DIRECT,owner,"getVm",VM,List.of(),fragment),object(1),
                PatchSwift.invoke(INVOKE_VIRTUAL,VM,"getFitnessHeight",LIVE,List.of(),1),object(1),
                PatchSwift.invoke(INVOKE_STATIC,INT,"valueOf",INT,List.of("I"),0),object(0),
                PatchSwift.invoke(INVOKE_VIRTUAL,LIVE,"k","V",List.of(OBJ),1,0));
    }
    private static Method confirm(Method m) {
        expect(m.toString().endsWith("(Ln9/r;"+PICKER+VIEW+")V") && AccessFlags.STATIC.isSet(m.getAccessFlags()));
        var b=new MethodImplementationBuilder(5);
        b.addInstruction(new BuilderInstruction22c(IGET_OBJECT,0,2,new ImmutableFieldReference("Ln9/r;","d",OBJ)));
        b.addInstruction(new BuilderInstruction21c(CHECK_CAST,0,new ImmutableTypeReference(STR)));
        b.addInstruction(PatchSwift.call("confirmHeight","I",List.of(STR),0));
        b.addInstruction(value(0));
        b.addInstruction(new BuilderInstruction21t(IF_EQZ,0,b.getLabel("done")));
        b.addInstruction(PatchSwift.invoke(INVOKE_STATIC,JNI,"setHeight","V",List.of("I"),0));
        for (var i:publish(PICKER,3)) b.addInstruction(i);
        b.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,DIALOG,"dismiss","V",List.of(),3));
        return finish(m,b);
    }
    private static Method initialChoice(Method m) {
        var b=new MutableMethodImplementation(m.getImplementation());
        var ins=b.getInstructions();
        int found=0;
        for (int i=0;i<ins.size()-1;i++) {
            if (ins.get(i) instanceof BuilderInstruction21c s && s.getOpcode()==CONST_STRING
                    && s.getReference().toString().isEmpty() && ref(ins.get(i+1),"Ln9/r;->d:"+OBJ)) {
                b.replaceInstruction(i,PatchSwift.call("heightChoice",STR,List.of()));
                b.addInstruction(i+1,object(s.getRegisterA()));
                found++;
            }
        }
        expect(found==1);
        return PatchSwift.with(m,b);
    }
    private static Method refresh(Method m,boolean avatar) {
        var b=avatar ? new MutableMethodImplementation(m.getImplementation()) : new MutableMethodImplementation(3);
        if (avatar) expect(b.getRegisterCount()==7 && ref(b.getInstructions().get(0),FRAGMENT+"->onResume()V"));
        int at=avatar ? 1 : 0;
        b.addInstruction(at++,PatchSwift.call("fitnessHeight","I",List.of()));
        b.addInstruction(at++,value(0));
        for (var i:publish(m.getDefiningClass(),avatar ? 6 : 2)) b.addInstruction(at++,i);
        if (!avatar) b.addInstruction(new BuilderInstruction10x(RETURN_VOID));
        refreshes++;
        return PatchSwift.with(m,b);
    }
    private static Method trimLog(Method m,int start,String next) {
        var b=new MutableMethodImplementation(m.getImplementation());
        var ins=b.getInstructions();
        expect(b.getTryBlocks().isEmpty());
        while (start<ins.size() && !ref(ins.get(start),next)) b.removeInstruction(start);
        expect(start<ins.size());
        return PatchSwift.with(m,b);
    }
    static Method adapt(Method m) {
        String c=m.getDefiningClass(), n=m.getName();
        if (c.equals(FIT) && n.equals("getHeight")) return PatchSwift.forward(m,"fitnessHeight");
        if (c.equals(FIT) && n.equals("isFitnessSupported")) return PatchSwift.forward(m,"hasHeightUi");
        if (c.equals(PatchSwift.STATE) && n.equals("getHeightOversea")) return PatchSwift.forward(m,"fitnessHeight");
        if (c.equals(MAIN) && n.equals("updateFitnessHeight")) return refresh(m,false);
        if (c.equals(AVATAR) && n.equals("onResume")) return refresh(m,true);
        if (c.equals(MAIN) && (n.equals(GUIDE+"26") || n.equals(GUIDE+"27"))) return open(m,true);
        if ((c.equals(MAIN) && n.equals("onViewCreated$lambda-12"))
                || (c.equals(AVATAR) && n.equals("onResume$lambda-6"))) return open(m,false);
        if (c.equals(PICKER)) {
            if (n.equals("onCreateView")) return initialChoice(m);
            if (n.equals("onCreateView$lambda-5$lambda-4")) return confirm(m);
            if (n.equals("onCreateView$lambda-1$lambda-0")) return mask(m,false);
            if (n.equals("onDismiss")) return mask(m,true);
        }
        // Keep the original Unity conversion and Keva cache, omit messages with
        // numeric height. Android logs should not carry manually entered values.
        if (c.equals(AVATAR) && n.equals("onResume$lambda-7"))
            return trimLog(m,2,AVATAR+"->getVm()"+VM);
        if (c.equals(JNI) && n.equals("setHeight"))
            return trimLog(m,1,PatchSwift.STATE+"->setFitnessHeight(I)V");
        if (c.equals(JNI) && n.equals("getHeight")) {
            var b=new MutableMethodImplementation(m.getImplementation());
            var ins=b.getInstructions();
            expect(ins.get(6).getOpcode()==IF_EQZ && ref(ins.get(5),"Lr5/a;->a("+STR+"I"+STR+")V"));
            for (int i=5;i>=3;i--) b.removeInstruction(i);
            return PatchSwift.with(m,b);
        }
        return null;
    }
    static void check() {
        expect(openers==4 && masks==2 && constructors==1 && refreshes==2);
        System.out.println("Verified V2 height service, four dialog entry points and AndroidX restoration");
    }
}
