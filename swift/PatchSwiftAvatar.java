import java.util.List;
import java.util.Set;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.*;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import static org.jf.dexlib2.Opcode.*;

/** Preserve Swift 2.0.5's Android storage requests and handle refusal on the V2 home page. */
final class PatchSwiftAvatar {
    static final String SW=PatchSwift.SW, HOME=SW+"fragment/SwiftMainFragment;",
        AVATAR=SW+"SwiftAvatarActivity;", DK=SW+"AvatarActivity;", INIT=SW+"data/SwiftVM$init$1;",
        FRAGMENT="Landroidx/fragment/app/Fragment;", ACTIVITY="Landroid/app/Activity;";
    static final String LEGACY="android.permission.WRITE_EXTERNAL_STORAGE";
    static int checks, launches, results, calibration, homeResults;
    private static void expect(boolean ok) {
        if (!ok) throw new IllegalStateException("Unexpected Swift avatar storage flow");
    }
    private static boolean ref(BuilderInstruction ins,String target) {
        return ins instanceof ReferenceInstruction r && r.getReference().toString().equals(target);
    }
    private static int index(List<BuilderInstruction> ins,String target) {
        for (int i=0;i<ins.size();i++) if (ref(ins.get(i),target)) return i;
        throw new IllegalStateException("Missing "+target);
    }
    private static BuilderInstruction35c virtual(int reg,String cls,String name,String result) {
        return new BuilderInstruction35c(INVOKE_VIRTUAL,1,reg,0,0,0,0,
                new ImmutableMethodReference(cls,name,List.of(),result));
    }
    private static void request(MutableMethodImplementation b,int at) {
        var ins=b.getInstructions();
        // Keep the stock check, launcher and permission string. A denied request can
        // itself cause onResume. Do not immediately put up a second system dialog.
        expect(b.getRegisterCount()==7 && ins.get(at+3).getOpcode()==IF_EQZ
                && ref(ins.get(at+4),HOME+"->requestPermissionLauncher:Landroidx/activity/result/b;")
                && ref(ins.get(at+5),"Landroidx/activity/result/b;->a(Ljava/lang/Object;Lx/c;)V"));
        var granted=(BuilderInstruction21t)ins.get(at+3);
        expect(granted.getRegisterA()==1 && ref(ins.get(granted.getTarget().getLocation().getIndex()),
                HOME+"->showAvatar()V"));
        b.addInstruction(at+4,virtual(6,FRAGMENT,"getActivity","Landroidx/fragment/app/FragmentActivity;"));
        b.addInstruction(at+5,new BuilderInstruction11x(MOVE_RESULT_OBJECT,1));
        b.addInstruction(at+6,PatchSwift.call("offerStorageRequest","Z",List.of(ACTIVITY),1));
        b.addInstruction(at+7,new BuilderInstruction11x(MOVE_RESULT,1));
        b.addInstruction(at+8,new BuilderInstruction21t(IF_EQZ,1,granted.getTarget()));
        launches++;
    }
    private static void homeResult(MutableMethodImplementation b) {
        var ins=b.getInstructions();
        int start=index(ins,FRAGMENT+"->getActivity()Landroidx/fragment/app/FragmentActivity;");
        expect(b.getRegisterCount()==4 && b.getTryBlocks().isEmpty()
                && ref(ins.get(start+3),ACTIVITY+"->finish()V")
                && ins.get(start+4).getOpcode()==RETURN_VOID);
        // The denial branch already made swiftAvatarDefault visible. Play its
        // bundled resource video instead of finishing the entire tracker app.
        b.replaceInstruction(start,virtual(2,HOME,"playWearModeVideo","V"));
        for (int i=3;i>0;i--) b.removeInstruction(start+i);
        var end=b.newLabelForIndex(start+1);
        // A late ActivityResult may arrive while FragmentManager is restoring views.
        b.addInstruction(0,virtual(2,FRAGMENT,"getView","Landroid/view/View;"));
        b.addInstruction(1,new BuilderInstruction11x(MOVE_RESULT_OBJECT,0));
        b.addInstruction(2,new BuilderInstruction21t(IF_EQZ,0,end));
        homeResults++;
    }
    private static void avatarResult(MutableMethodImplementation b) {
        var ins=b.getInstructions();
        int read=-1;
        for (int i=0;i<ins.size();i++) if (ins.get(i).getOpcode()==AGET) {
            expect(read==-1);
            read=i;
        }
        expect(read>0 && b.getRegisterCount()==8 && ins.get(read+1).getOpcode()==IF_NEZ
                && ((BuilderInstruction23x)ins.get(read)).getRegisterB()==7);
        // Android may deliver empty arrays when the user cancels a permission
        // request. Route them through the existing denial path, never array[0].
        var refused=(BuilderInstruction21t)ins.get(read+1);
        b.addInstruction(read,new BuilderInstruction12x(ARRAY_LENGTH,0,7));
        b.addInstruction(read+1,new BuilderInstruction21t(IF_EQZ,0,refused.getTarget()));
        results++;
    }
    static Method adapt(Method m) {
        String c=m.getDefiningClass(),n=m.getName();
        if (!Set.of(HOME,INIT,AVATAR,DK).contains(c)) return null;
        var b=new MutableMethodImplementation(m.getImplementation());
        var ins=b.getInstructions();
        if (c.equals(HOME) && n.equals("requestPermissionLauncher$lambda-0")) {
            homeResult(b);
            return PatchSwift.with(m,b);
        }
        if ((c.equals(AVATAR)||c.equals(DK)) && n.equals("onRequestPermissionsResult")) {
            avatarResult(b);
            return PatchSwift.with(m,b);
        }
        boolean changed=false;
        for (int i=ins.size()-1;i>=0;i--) {
            if (ref(ins.get(i),LEGACY)) {
                expect(ref(ins.get(i+1),"Ly/a;->a(Landroid/content/Context;Ljava/lang/String;)I"));
                checks++;
                if (c.equals(HOME) && n.equals("onResume")) {
                    request(b,i);
                    changed=true;
                }
            } else if ((c.equals(HOME)||c.equals(INIT)) && ref(ins.get(i),PatchSwift.REPO+"->getSwiftCalibState()I")) {
                // Keep the original hardware failure code in the SDK and repository.
                // An unknown calibration must not open Unity or advertise "recalibrate".
                var result=(BuilderInstruction11x)ins.get(i+1);
                expect(result.getOpcode()==MOVE_RESULT);
                int reg=result.getRegisterA();
                b.addInstruction(i+2,PatchSwift.call("uiCalibration","I",List.of("I"),reg));
                b.addInstruction(i+3,new BuilderInstruction11x(MOVE_RESULT,reg));
                calibration++;
                changed=true;
            }
        }
        return changed ? PatchSwift.with(m,b) : null;
    }
    static void check() {
        expect(checks==10 && launches==1 && results==2 && calibration==6 && homeResults==1);
        System.out.println("Verified 10 stock storage checks, launcher, cancellation and calibration UI");
    }
}
