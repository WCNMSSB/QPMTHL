import java.util.*;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.*;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.*;
import org.jf.dexlib2.immutable.ImmutableMethodImplementation;
import org.jf.dexlib2.immutable.reference.*;
import static org.jf.dexlib2.Opcode.*;

/** Patch only the OS seams of the pinned Swift 2.0.5 calibration flow. */
final class PatchSwiftCalibration {
    private static final String PANEL=PatchSwift.SW+"xr/VSTPanel;", VIEW="Landroid/view/View;",
        RECEIVER=PatchSwift.SW+"receiver/SwiftReceiver;", INTENT="Landroid/content/Intent;",
        TICK=PatchSwift.SW+"xr/VSTPanel$5;", DEGREES=PatchSwift.SW+"xr/VSTPanel$OnDegreeChangedCallback;",
        CHECK=PatchSwift.SW+"utils/SwiftUtils;->getCalibrationErrorCode()I";
    private static int launch, paths, sinks, receivers, pitch, ctr, helpers, redacted;
    static void check() {
        expect(launch==2 && paths==1 && sinks==2 && receivers==2 && pitch==1 && ctr==1 &&
                helpers==2 && redacted==4);
        System.out.println("Verified stock V2 calibration gates, XR view hooks and headset callback");
    }
    private static void expect(boolean ok) {
        if (!ok) throw new IllegalStateException("Unexpected Swift calibration bytecode");
    }
    private static boolean ref(Instruction i,String name) {
        return i instanceof ReferenceInstruction r && r.getReference().toString().equals(name);
    }
    private static int at(List<? extends Instruction> instructions,int offset) {
        for (int i=0;i<instructions.size();i++) {
            if (offset==0) return i;
            offset-=instructions.get(i).getCodeUnits()*2;
        }
        throw new IllegalStateException("Unexpected calibration offset");
    }
    // These straight-line slices are specific to the verified sparrow DEX. Never
    // retain the PXR notification client's monitor, exception table or callbacks.
    private static Method slices(Method m,int regs,int... ranges) {
        expect(m.getImplementation().getRegisterCount()==regs);
        List<Instruction> all=new ArrayList<>(), result=new ArrayList<>();
        m.getImplementation().getInstructions().forEach(all::add);
        for (int i=0;i<ranges.length;i+=2) {
            for (Instruction ins:all.subList(at(all,ranges[i]),at(all,ranges[i+1]))) {
                expect(!(ins instanceof OffsetInstruction) && ins.getOpcode()!=MOVE_EXCEPTION);
                result.add(ins);
            }
        }
        result.add(new BuilderInstruction10x(RETURN_VOID));
        return PatchSwift.with(m,new ImmutableMethodImplementation(regs,result,List.of(),List.of()));
    }
    private static Method route(Method m) {
        var b=new MutableMethodImplementation(m.getImplementation());
        var list=b.getInstructions();
        // Work backwards so the first launcher's byte offsets remain the stock ones.
        for (int offset:new int[]{0x298,0x122}) {
            int i=at(list,offset);
            boolean single=offset==0x298;
            expect(ref(list.get(i-3),CHECK) && list.get(i-2).getOpcode()==MOVE_RESULT &&
                    list.get(i-1).getOpcode()==IF_NEZ && ref(list.get(i),PANEL+"->getInstance()"+PANEL)
                    && list.get(i+1) instanceof BuilderInstruction11x result &&
                    result.getOpcode()==MOVE_RESULT_OBJECT &&
                    list.get(i+2) instanceof BuilderInstruction35c target &&
                    result.getRegisterA()==target.getRegisterC() &&
                    ref(target,PANEL+(single?"->showVST(I)V":"->showVST(II)V")));
            var op=(BuilderInstruction35c)list.get(i+2);
            b.replaceInstruction(i, single
                ? PatchSwift.call("openCalibration","V",List.of("I"),op.getRegisterD())
                : PatchSwift.call("openCalibration","V",List.of("I","I"),op.getRegisterD(),op.getRegisterE()));
            b.removeInstruction(i+2);
            b.removeInstruction(i+1);
            launch++;
        }
        return PatchSwift.with(m,b);
    }
    private static Method angle(Method m) {
        // The original periodic task runs off the UI thread. Snapshot the synchronized
        // callback set so teardown cannot invalidate its iterator. No pose => no event.
        var b=new MethodImplementationBuilder(7);
        b.addInstruction(PatchSwift.call("xrPitch","D",List.of()));
        b.addInstruction(new BuilderInstruction11x(MOVE_RESULT_WIDE,0));
        b.addInstruction(new BuilderInstruction23x(CMPL_DOUBLE,2,0,0));
        b.addInstruction(new BuilderInstruction21t(IF_NEZ,2,b.getLabel("done")));
        b.addInstruction(new BuilderInstruction22c(IGET_OBJECT,2,6,
                new ImmutableFieldReference(TICK,"this$0",PANEL)));
        b.addInstruction(PatchSwift.invoke(INVOKE_STATIC,PANEL,"access$700","Ljava/util/Set;",List.of(PANEL),2));
        b.addInstruction(new BuilderInstruction11x(MOVE_RESULT_OBJECT,2));
        b.addInstruction(PatchSwift.invoke(INVOKE_INTERFACE,"Ljava/util/Set;","toArray","[Ljava/lang/Object;",List.of(),2));
        b.addInstruction(new BuilderInstruction11x(MOVE_RESULT_OBJECT,2));
        b.addInstruction(new BuilderInstruction12x(ARRAY_LENGTH,3,2));
        b.addInstruction(new BuilderInstruction11n(CONST_4,4,0));
        b.addLabel("next");
        b.addInstruction(new BuilderInstruction22t(IF_GE,4,3,b.getLabel("done")));
        b.addInstruction(new BuilderInstruction23x(AGET_OBJECT,5,2,4));
        b.addInstruction(new BuilderInstruction21c(CHECK_CAST,5,new ImmutableTypeReference(DEGREES)));
        b.addInstruction(new BuilderInstruction35c(INVOKE_INTERFACE,3,5,0,1,0,0,
                new ImmutableMethodReference(DEGREES,"onDegreeChanged",List.of("D"),"V")));
        b.addInstruction(new BuilderInstruction22b(ADD_INT_LIT8,4,4,1));
        b.addInstruction(new BuilderInstruction10t(GOTO,b.getLabel("next")));
        b.addLabel("done");
        b.addInstruction(new BuilderInstruction10x(RETURN_VOID));
        pitch++;
        return PatchSwift.with(m,b.getMethodImplementation());
    }
    static Method adapt(Method m) {
        String c=m.getDefiningClass(), n=m.getName();
        boolean degree=c.equals(PatchSwift.SW+"xr/VSTPanel$1;") && n.equals("onDegreeChanged");
        if (degree || (c.equals(PANEL) && (n.equals("lambda$new$29") || n.equals("lambda$new$30")))) {
            // The original log messages stringify headset angles or a whole device/event.
            // Leave low battery, state change and angle transition branches intact.
            var b=new MutableMethodImplementation(m.getImplementation());
            var ins=b.getInstructions();
            int first=at(ins,degree?0x24:0);
            int last=at(ins,degree?0x76:n.endsWith("29")?0x26:0x36);
            expect(ref(ins.get(first),"Ljava/lang/StringBuilder;") &&
                    ref(ins.get(last),"Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I"));
            for (int i=last;i>=first;i--) b.removeInstruction(i);
            redacted++;
            return PatchSwift.with(m,b);
        }
        if (c.equals(PatchSwift.SW+"fragment/SwiftAvatarFragment;") || c.equals(PatchSwift.SW+"SwiftAvatarActivity;")) {
            // Run before the height refresh pass, which also owns the embedded preview's onResume.
            var b=new MutableMethodImplementation(m.getImplementation());
            var list=b.getInstructions();
            boolean changed=false;
            String player="Lcom/unity3d/player/UnityPlayer;";
            // With storage permission the standalone Activity calls finish/exit
            // instead of UnityPlayer.pause. Release on both branches.
            if (c.equals(PatchSwift.SW+"SwiftAvatarActivity;") && n.equals("onPause")) {
                expect(b.getRegisterCount()==4 && ref(list.get(0),"Landroid/app/Activity;->onPause()V")
                        && ref(list.get(at(list,0x54)),c+"->mUnityPlayer:"+player));
                b.addInstruction(1,new BuilderInstruction22c(IGET_OBJECT,0,3,
                        new ImmutableFieldReference(c,"mUnityPlayer",player)));
                b.addInstruction(2,PatchSwift.call("previewPaused","V",List.of(VIEW),0));
                return PatchSwift.with(m,b);
            }
            for (int i=list.size()-1;i>=0;--i) {
                if (!(list.get(i) instanceof BuilderInstruction35c call)) continue;
                boolean start=ref(call,player+"->resume()V");
                if (!start && !ref(call,player+"->pause()V") && !ref(call,player+"->destroy()V")
                        && !ref(call,player+"->quit()V")) continue;
                expect(call.getOpcode()==INVOKE_VIRTUAL && call.getRegisterCount()==1);
                var hook=PatchSwift.call(start?"previewResumed":"previewPaused","V",List.of(VIEW),call.getRegisterC());
                if (start) b.addInstruction(i+1,hook);
                else {
                    b.replaceInstruction(i,hook);
                    b.addInstruction(i+1,call);
                }
                changed=true;
            }
            return changed ? PatchSwift.with(m,b) : m;
        }
        if (c.equals(RECEIVER) && n.equals("onReceive")) return route(m);
        if (c.equals(TICK) && n.equals("run")) return angle(m);
        if (c.equals(PatchSwift.UTILS)) {
            if (n.equals("launchAdjustFloorHeight")) return PatchSwift.forward(m,"adjustFloor");
            if (n.equals("startVST") || n.equals("stopVST")) {
                helpers++;
                return PatchSwift.forward(m,n.equals("startVST")?"calibrationShown":"calibrationClosed");
            }
            if (n.equals("getLaunchCalibrationIntent")) {
                var b=new MutableMethodImplementation(m.getImplementation());
                int i=at(b.getInstructions(),0x6a);
                expect(b.getInstructions().get(i) instanceof BuilderInstruction11x ret &&
                        ret.getOpcode()==RETURN_OBJECT && ret.getRegisterA()==3);
                // Includes the stock PendingIntent.getBroadcast notification path.
                b.addInstruction(i,PatchSwift.call("targetCalibration","V",List.of(INTENT),3));
                paths++;
                return PatchSwift.with(m,b);
            }
        }
        if (!c.equals(PANEL)) return m;
        if (n.equals("addView") || n.equals("removeView")) {
            boolean add=n.equals("addView");
            expect(m.getParameterTypes().size()==(add?3:1) &&
                    m.getParameterTypes().get(0).toString().equals(VIEW));
            var b=new MutableMethodImplementation(add?4:2);
            b.addInstruction(add ? PatchSwift.call("attachPanel","V",List.of(VIEW,"I"),1,2)
                    : PatchSwift.call("detachPanel","V",List.of(VIEW),1));
            b.addInstruction(new BuilderInstruction10x(RETURN_VOID));
            sinks++;
            return PatchSwift.with(m,b);
        }
        if (n.equals("registerPxrNs") || n.equals("unregisterPxrNs")) {
            // Preserve both real SwiftRepo battery and status callback registrations.
            receivers++;
            return n.startsWith("un") ? slices(m,3,0x44,0x60) : slices(m,5,0,0x1c);
        }
        if (n.equals("<init>") && m.getParameterTypes().isEmpty()) {
            ctr++;
            return slices(m,5,0,0xe8,0xf6,0x124,0x17a,0x1c4);
        }
        if (n.equals("showVST") && m.getParameterTypes().size()==1) {
            var b=new MutableMethodImplementation(m.getImplementation());
            int first=at(b.getInstructions(),0xd8),end=at(b.getInstructions(),0x114);
            expect(ref(b.getInstructions().get(end),PatchSwift.STATE+"->saveFitnessHeightAfterCalibraGuide(I)V"));
            // Do not print the user's current and prior height to logcat.
            for (int i=end-1;i>=first;i--) b.removeInstruction(i);
            redacted++;
            return PatchSwift.with(m,b);
        }
        return m;
    }
}
