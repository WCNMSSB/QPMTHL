import java.util.*;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.*;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.reference.*;
import static org.jf.dexlib2.Opcode.*;

/** Keep AndroidX's restored guide and retail back stack across Quest window recreation. */
final class PatchSwiftRestore {
    static final String WEAR=PatchSwift.SW+"fragment/WearModeFragment;", STR=PatchSwift.STR,
        COVER=PatchSwift.SW+"cover/CoverActivity;", HOME=PatchSwiftAvatar.HOME,
        FRAGMENT=PatchSwiftFit.FRAGMENT, FM=PatchSwiftFit.FM, TX="Landroidx/fragment/app/FragmentTransaction;",
        BUNDLE="Landroid/os/Bundle;", KEY="dev.qph.swift.wearSource", TAG="dev.qph.swift.home";
    private static int constructors,reads,cover,home;

    private static void expect(boolean ok) {
        if (!ok) throw new IllegalStateException("Unexpected Swift 2.0.5 fragment lifecycle");
    }
    private static int find(List<BuilderInstruction> code,String ref) {
        int found=-1;
        for (int i=0;i<code.size();i++) if (code.get(i) instanceof ReferenceInstruction r &&
                r.getReference().toString().equals(ref)) {
            expect(found<0);
            found=i;
        }
        expect(found>=0);
        return found;
    }
    private static BuilderInstruction21c string(int reg,String value) {
        return new BuilderInstruction21c(CONST_STRING,reg,new ImmutableStringReference(value));
    }

    // FragmentManager constructs the fragment first, then restores its arguments.
    // Keep the three original caller strings and the original constructor setup.
    private static Method wear(Method m) {
        var b=new MutableMethodImplementation(m.getImplementation());
        var ins=b.getInstructions();
        int pos=find(ins,WEAR+"->from:"+STR);
        var field=(BuilderInstruction22c)ins.get(pos);
        if (m.getName().equals("<init>")) {
            expect(b.getRegisterCount()==4 && field.getOpcode()==IPUT_OBJECT
                    && field.getRegisterA()==3 && field.getRegisterB()==2);
            b.addInstruction(++pos,new BuilderInstruction21c(NEW_INSTANCE,0,new ImmutableTypeReference(BUNDLE)));
            b.addInstruction(++pos,PatchSwift.invoke(INVOKE_DIRECT,BUNDLE,"<init>","V",List.of(),0));
            b.addInstruction(++pos,string(1,KEY));
            b.addInstruction(++pos,PatchSwift.invoke(INVOKE_VIRTUAL,BUNDLE,"putString","V",List.of(STR,STR),0,1,3));
            b.addInstruction(++pos,PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,"setArguments","V",List.of(BUNDLE),2,0));
            constructors++;
        } else {
            expect(field.getOpcode()==IGET_OBJECT);
            b.replaceInstruction(pos,PatchSwift.invoke(INVOKE_DIRECT,WEAR,"qphSource",STR,List.of(),field.getRegisterB()));
            b.addInstruction(pos+1,new BuilderInstruction11x(MOVE_RESULT_OBJECT,field.getRegisterA()));
            reads++;
        }
        return PatchSwift.with(m,b);
    }
    static void addMethods(String name,List<Method> methods) {
        if (!name.equals(WEAR)) return;
        expect(methods.stream().filter(m->m.getName().equals("<init>")).count()==1);
        var ctor=new MethodImplementationBuilder(2);
        ctor.addInstruction(string(0,"main"));
        ctor.addInstruction(PatchSwift.invoke(INVOKE_DIRECT,WEAR,"<init>","V",List.of(STR),1,0));
        ctor.addInstruction(new BuilderInstruction10x(RETURN_VOID));
        methods.add(new ImmutableMethod(WEAR,"<init>",List.of(),"V",
                AccessFlags.PUBLIC.getValue()|AccessFlags.CONSTRUCTOR.getValue(),Set.of(),Set.of(),
                ctor.getMethodImplementation()));
        var source=new MethodImplementationBuilder(3);
        source.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,"getArguments",BUNDLE,List.of(),2));
        source.addInstruction(new BuilderInstruction11x(MOVE_RESULT_OBJECT,0));
        source.addInstruction(new BuilderInstruction21t(IF_EQZ,0,source.getLabel("legacy")));
        source.addInstruction(string(1,KEY));
        source.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,BUNDLE,"getString",STR,List.of(STR),0,1));
        source.addInstruction(new BuilderInstruction11x(MOVE_RESULT_OBJECT,0));
        source.addInstruction(new BuilderInstruction21t(IF_NEZ,0,source.getLabel("done")));
        // Older saved tasks have no source argument. Only CoverActivity launches
        // the guide, where the confirm button must enter V2 instead of popping.
        source.addLabel("legacy");
        source.addInstruction(PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,"getActivity",
                "Landroidx/fragment/app/FragmentActivity;",List.of(),2));
        source.addInstruction(new BuilderInstruction11x(MOVE_RESULT_OBJECT,0));
        source.addInstruction(new BuilderInstruction22c(INSTANCE_OF,0,0,new ImmutableTypeReference(COVER)));
        source.addInstruction(new BuilderInstruction21t(IF_EQZ,0,source.getLabel("field")));
        source.addInstruction(string(0,"cover"));
        source.addInstruction(new BuilderInstruction11x(RETURN_OBJECT,0));
        source.addLabel("field");
        source.addInstruction(new BuilderInstruction22c(IGET_OBJECT,0,2,new ImmutableFieldReference(WEAR,"from",STR)));
        source.addLabel("done");
        source.addInstruction(new BuilderInstruction11x(RETURN_OBJECT,0));
        methods.add(new ImmutableMethod(WEAR,"qphSource",List.of(),STR,AccessFlags.PRIVATE.getValue(),
                Set.of(),Set.of(),source.getMethodImplementation()));
    }
    private static Method guide(Method m) {
        var b=new MutableMethodImplementation(m.getImplementation());
        var ins=b.getInstructions();
        int pos=find(ins,FM+"->beginTransaction()"+TX);
        int add=find(ins,TX+"->add(I"+FRAGMENT+")"+TX);
        var container=(BuilderInstruction31i)ins.get(add-1);
        expect(b.getRegisterCount()==3 && container.getRegisterA()==0 && ins.get(ins.size()-1).getOpcode()==RETURN_VOID);
        var done=b.newLabelForIndex(ins.size()-1);
        b.addInstruction(pos++,new BuilderInstruction31i(CONST,0,container.getNarrowLiteral()));
        b.addInstruction(pos++,PatchSwift.invoke(INVOKE_VIRTUAL,FM,"findFragmentById",FRAGMENT,List.of("I"),1,0));
        b.addInstruction(pos++,new BuilderInstruction11x(MOVE_RESULT_OBJECT,2));
        b.addInstruction(pos,new BuilderInstruction21t(IF_NEZ,2,done));
        cover++;
        return PatchSwift.with(m,b);
    }
    private static Method retail(Method m) {
        var b=new MutableMethodImplementation(m.getImplementation());
        var ins=b.getInstructions();
        // Wear and settings use addToBackStack on top of the home fragment.
        // Looking up the last view by ID would return the overlay, losing the
        // restored home and its ActivityResult registrations on replace().
        int read=find(ins,FM+"->findFragmentById(I)"+FRAGMENT);
        int set=find(ins,HOME+"->setEnterFunc(I)V");
        int attach=set-7;
        int replace=find(ins,TX+"->replace(I"+FRAGMENT+")"+TX);
        int resume=find(ins,PatchSwift.RETAIL+"->getVm()"+PatchSwift.SW+"data/SwiftVM;");
        expect(b.getRegisterCount()==13 && read<attach && set<replace && replace<resume
                && ((BuilderInstruction35c)ins.get(read)).getRegisterC()==12
                && ins.get(attach) instanceof BuilderInstruction22c field && field.getOpcode()==IPUT_OBJECT
                && field.getRegisterA()==12 && field.getReference().toString().equals(PatchSwift.RETAIL+"->fragment:"+HOME)
                && ((BuilderInstruction35c)ins.get(set)).getRegisterC()==12);
        var done=b.newLabelForIndex(resume);
        b.replaceInstruction(replace,PatchSwift.invoke(INVOKE_VIRTUAL,TX,"replace",TX,List.of("I",FRAGMENT,STR),12,0,1,3));
        b.addInstruction(replace,string(3,TAG));
        // The entry intent was already delivered to a restored fragment. Do not
        // replay a device-found or height-dialog action on window recreation.
        b.addInstruction(attach+1,PatchSwift.invoke(INVOKE_VIRTUAL,FRAGMENT,"isAdded","Z",List.of(),12));
        b.addInstruction(attach+2,new BuilderInstruction11x(MOVE_RESULT,3));
        b.addInstruction(attach+3,new BuilderInstruction21t(IF_NEZ,3,done));
        b.replaceInstruction(read,PatchSwift.invoke(INVOKE_VIRTUAL,FM,"findFragmentByTag",FRAGMENT,List.of(STR),12,3));
        b.addInstruction(read,string(3,TAG));
        home++;
        return PatchSwift.with(m,b);
    }
    static Method adapt(Method m) {
        String cls=m.getDefiningClass(),name=m.getName();
        if (cls.equals(WEAR) && (name.equals("<init>") || name.equals("onViewCreated")
                || name.equals("onViewCreated$lambda-2"))) return wear(m);
        if (cls.equals(COVER) && name.equals("onCreate")) return guide(m);
        if (cls.equals(PatchSwift.RETAIL) && name.equals("onCreate")) return retail(m);
        return m;
    }
    static void check() {
        expect(constructors==1 && reads==2 && cover==1 && home==1);
        System.out.println("Verified WearModeFragment restoration, guide and retail back stack");
    }
}
