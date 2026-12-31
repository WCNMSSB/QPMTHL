import java.util.List;
import org.jf.dexlib2.builder.*;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.*;
import org.jf.dexlib2.immutable.reference.ImmutableFieldReference;
import static org.jf.dexlib2.Opcode.*;

/** PvrSwift 2.0.5: keep both original wear-mode switches and settings actions. */
final class PatchSwiftFloor {
    private static final String SW=PatchSwift.SW, VIEW="Landroid/view/View;", TEXT="Landroid/widget/TextView;",
        PLAYER="Lcom/unity3d/player/UnityPlayer;", EVENT=SW+"profile/SwiftV2Event;",
        HOME=SW+"fragment/SwiftAvatarFragment;", ACTIVITY=SW+"SwiftAvatarActivity;",
        FLOOR=PatchSwift.UTILS+"->getFloorHeight()F", STRINGS=SW+"v2/R$string;";

    private static void expect(boolean ok) {
        if (!ok) throw new IllegalStateException("Unexpected Swift preview floor flow");
    }
    private static int at(List<BuilderInstruction> ins,int offset) {
        for (int i=0;i<ins.size();i++) {
            if (offset==0) return i;
            offset-=ins.get(i).getCodeUnits()*2;
        }
        throw new IllegalStateException("Invalid Swift preview offset");
    }
    private static void verify(List<BuilderInstruction> ins,int offset,String name) {
        expect(ins.get(at(ins,offset)) instanceof ReferenceInstruction ref &&
                ref.getReference().toString().equals(name));
    }
    private static BuilderInstruction player(String owner,int to,int from) {
        return new BuilderInstruction22c(IGET_OBJECT,to,from,new ImmutableFieldReference(owner,"mUnityPlayer",PLAYER));
    }
    private static BuilderInstruction message(String name) {
        return new BuilderInstruction21c(SGET,6,new ImmutableFieldReference(STRINGS,name,"I"));
    }
    // Replace in reverse offset order. Preserve the first instruction's incoming labels.
    private static void replace(MutableMethodImplementation b,int start,int end,BuilderInstruction... added) {
        var ins=b.getInstructions();
        int first=at(ins,start),last=at(ins,end);
        for (int i=last-1;i>first;i--) b.removeInstruction(i);
        b.replaceInstruction(first,added[0]);
        for (int i=1;i<added.length;i++) b.addInstruction(first+i,added[i]);
    }
    private static void ready(MutableMethodImplementation b,boolean home) {
        var list=b.getInstructions();
        int owner=home?8:9;
        int wear=home?0x42:0xd8;
        expect(b.getRegisterCount()==owner+2);
        verify(list,wear,PatchSwift.UTILS+"->getWearMode()Ljava/lang/String;");
        verify(list,home?0xa2:0x11a,FLOOR);
        verify(list,home?0x120:0x184,STRINGS+"->swift2_adjust_floor_message:I");
        verify(list,home?0x1b6:0x204,TEXT+"->setText(Ljava/lang/CharSequence;)V");
        verify(list,home?0x1c0:0x20e,"height_avatar_floor");
        verify(list,home?0x1da:0x228,"height_diff");
        verify(list,home?0x206:0x250,"is_abnormal");
        verify(list,home?0x222:0x274,EVENT+"->report()V");
        // Keep Swift's event, source package and TextView. Delay its measurement
        // until both data sources are valid, even if the first frame arrives late.
        replace(b,home?0x222:0x274,home?0x228:0x27a,
                PatchSwift.call("previewTips","V",List.of(VIEW,TEXT,"I",EVENT),5,4,6,owner));
        replace(b,home?0x1ca:0x218,home?0x212:0x25c,new BuilderInstruction10x(NOP));
        b.addInstruction(at(list,home?0x1bc:0x20a),new BuilderInstruction12x(MOVE_OBJECT,4,home?8:0));

        // Select the existing fallback text first, without reading a placeholder
        // position or logging coordinates. Preserve the ToB warning resource.
        if (home) {
            verify(list,0x100,HOME+"->binding:"+SW+"v2/databinding/FragmentSwiftAvatarBinding;");
            verify(list,0x110,PatchSwift.UTILS+"->toBDevice:Z");
            verify(list,0x126,STRINGS+"->swift2_adjust_floor_or_height_message:I");
            Label normal=b.newLabelForIndex(at(list,0x134));
            replace(b,0x92,0x134,
                    new BuilderInstruction22c(IGET_OBJECT,8,8,new ImmutableFieldReference(HOME,"binding",
                            SW+"v2/databinding/FragmentSwiftAvatarBinding;")),
                    message("swift2_adjust_floor_message"),
                    new BuilderInstruction21c(SGET_BOOLEAN,7,new ImmutableFieldReference(PatchSwift.UTILS,"toBDevice","Z")),
                    new BuilderInstruction21t(IF_NEZ,7,normal),
                    message("swift2_adjust_floor_or_height_message"));
        } else replace(b,0x10e,0x18a,message("swift2_adjust_floor_message"));
        // Save the player before Swift reuses the owner register for its label.
        // Mode 1 always bypasses adjustment, including on a reused player.
        int pos=at(list,wear);
        b.addInstruction(pos,player(home?HOME:ACTIVITY,5,owner));
        b.addInstruction(pos+1,PatchSwift.call("resetPreviewTips","V",List.of(VIEW),5));
    }
    private static void click(MutableMethodImplementation b,boolean home) {
        var list=b.getInstructions();
        expect(b.getRegisterCount()==4);
        verify(list,0xe,"click_avatar_set_floor");
        verify(list,home?0x38:0x34,FLOOR);
        verify(list,home?0x52:0x4e,"height_diff");
        verify(list,home?0x7c:0x78,PatchSwift.UTILS+"->launchAdjustFloorHeight(Landroid/content/Context;)V");
        // NaN skips only height_diff. Keep the button functional with no sample.
        Label next=b.newLabelForIndex(at(list,home?0x5e:0x5a));
        replace(b,0x28,home?0x42:0x3e,player(home?HOME:ACTIVITY,0,2),
                PatchSwift.call("previewDifference","F",List.of(VIEW),0),
                new BuilderInstruction11x(MOVE_RESULT,0),new BuilderInstruction23x(CMPL_FLOAT,1,0,0),
                new BuilderInstruction21t(IF_NEZ,1,next));
    }
    static Method adapt(Method m) {
        boolean home=m.getDefiningClass().equals(HOME);
        if (!home && !m.getDefiningClass().equals(ACTIVITY)) return m;
        boolean ready=m.getName().equals(home?"onCreateView$lambda-4$lambda-2$lambda-1":
                "setUpLoading$lambda-9$lambda-8$lambda-7");
        if (!ready && !m.getName().equals(home?"onCreateView$lambda-4$lambda-3":
                "setUpLoading$lambda-9$lambda-8$lambda-7$lambda-6")) return m;
        var b=new MutableMethodImplementation(m.getImplementation());
        expect(b.getTryBlocks().isEmpty());
        if (ready) ready(b,home); else click(b,home);
        return PatchSwift.with(m,b);
    }
}
