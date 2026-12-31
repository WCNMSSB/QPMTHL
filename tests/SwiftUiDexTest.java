import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.*;
import org.jf.dexlib2.iface.instruction.formats.Instruction35c;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.TypeReference;

/** Inspect the signed APK, including branches the host-side Android stubs cannot execute.
 * Byte offsets below belong to the pinned PvrSwift 2.0.5 input and its patched DEX. */
public final class SwiftUiDexTest {
    static final String SW="Lcom/pvr/swift/", P="Ldev/qph/swift/Platform;->";
    static final String COVER=SW+"cover/CoverFragment;", UTILS=SW+"utils/Utils;";
    static final String SETTINGS=SW+"fragment/SettingFragment;", RETAIL=SW+"fragment/SwiftSettingFragment;";
    static final String HOME=SW+"fragment/SwiftMainFragment;", AVATAR=SW+"fragment/SwiftAvatarFragment;";
    static final String PICKER=SW+"help/HeightSettingsFragment;", DIALOG="Landroidx/fragment/app/DialogFragment;";
    static final String WRITE="android.permission.WRITE_EXTERNAL_STORAGE";
    static final String CHECK="Ly/a;->a(Landroid/content/Context;Ljava/lang/String;)I";
    static DexBackedDexFile dex;
    static Map<Integer,Instruction> code;
    static void method(String cls,String name) {
        method(cls,name,null);
    }
    static void method(String cls,String name,String descriptor) {
        code=new TreeMap<>();
        for (var c:dex.getClasses()) if (cls.equals(c.getType())) {
            for (var m:c.getMethods()) if (m.getName().equals(name)) {
                if (descriptor!=null && !m.toString().equals(cls+"->"+name+descriptor)) continue;
                assert code.isEmpty():name;
                int offset=0;
                for (var ins:m.getImplementation().getInstructions()) {
                    code.put(offset,ins);
                    offset+=ins.getCodeUnits()*2;
                }
            }
            break;
        }
        assert !code.isEmpty():cls+name;
    }
    static void absent(String... targets) {
        for (var i:code.values()) if (i instanceof ReferenceInstruction ref) {
            for (String target:targets) assert !ref.getReference().toString().contains(target):target;
        }
    }
    static void storage() {
        // Check the actual permission argument as well as both the grant and refusal paths.
        method(HOME,"<init>");
        calls("Lb/c;-><init>()V","Landroidx/fragment/app/Fragment;->registerForActivityResult(",
              HOME+"->requestPermissionLauncher:");
        method(HOME,"onResume");
        ref(0xe8,WRITE);
        ref(0xec,CHECK);
        branch(0xf4,Opcode.IF_EQZ,1,0x118);
        ref(0x100,P+"offerStorageRequest(Landroid/app/Activity;)Z");
        branch(0x108,Opcode.IF_EQZ,1,0x118);
        ref(0x110,"Landroidx/activity/result/b;->a(Ljava/lang/Object;Lx/c;)V");
        assert ((Instruction35c)code.get(0x110)).getRegisterD()==((OneRegisterInstruction)code.get(0xe8)).getRegisterA();
        ref(0x118,HOME+"->showAvatar()V");
        method(HOME,"requestPermissionLauncher$lambda-0");
        branch(8,Opcode.IF_EQZ,0,0x54);
        branch(0x24,Opcode.IF_EQZ,3,0x30);
        ref(0x28,HOME+"->showAvatar()V");
        ref(0x4e,HOME+"->playWearModeVideo()V");
        assert code.get(0x54).getOpcode()==Opcode.RETURN_VOID;
        absent("->finish(","->requestPermissions(",P+"offerStorageRequest");
        method(HOME,"showAvatar");
        ref(4,SW+"data/SwiftRepo;->getSwiftCalibState()I");
        ref(0xc,P+"uiCalibration(I)I");
        ref(0xc2,WRITE);
        ref(0xc6,CHECK);
        branch(0xd8,Opcode.IF_NEZ,1,0x180);
        branch(0xdc,Opcode.IF_EQZ,0,0x180);
        ref(0x15e,AVATAR+"-><init>()V");
        ref(0x1ca,HOME+"->playWearModeVideo()V");
        method(SW+"data/SwiftRepo;","getSwiftCalibState");
        ref(4,SW+"sdk/SwiftAdapter;->getSwiftCalibState()I");
        absent(P+"uiCalibration");
        // Both the ActivityResult launcher and the independent previews end in Android's request API.
        method("Ly/a;","a","(Landroid/content/Context;Ljava/lang/String;)I");
        ref(0x58,"Landroid/content/Context;->checkPermission(Ljava/lang/String;II)I");
        method("Lb/c;","a","(Landroid/content/Context;Ljava/lang/Object;)Landroid/content/Intent;");
        ref(0x28,"androidx.activity.result.contract.action.REQUEST_PERMISSIONS");
        ref(0x32,"androidx.activity.result.contract.extra.PERMISSIONS");
        method("Lb/c;","b","(Landroid/content/Context;Ljava/lang/Object;)Lb/a$a;");
        ref(0x18,CHECK);
        method("Lb/c;","c","(ILandroid/content/Intent;)Ljava/lang/Object;");
        ref(0xc,"androidx.activity.result.contract.extra.PERMISSION_GRANT_RESULTS");
        branch(0,Opcode.IF_EQZ,5,0x56);
        ref(0x56,"Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;");
        method("Landroidx/activity/ComponentActivity$b;","b","(ILb/a;Ljava/lang/Object;Lx/c;)V");
        ref(0x94,"androidx.activity.result.contract.action.REQUEST_PERMISSIONS");
        ref(0xba,"Lx/a;->c(Landroid/app/Activity;[Ljava/lang/String;I)V");
        method("Lx/a;","c","(Landroid/app/Activity;[Ljava/lang/String;I)V");
        ref(0xec,"Lx/a$c;->b(Landroid/app/Activity;[Ljava/lang/String;I)V");
        method("Lx/a$c;","b","(Landroid/app/Activity;[Ljava/lang/String;I)V");
        ref(0,"Landroid/app/Activity;->requestPermissions([Ljava/lang/String;I)V");
        for (String activity:List.of(SW+"AvatarActivity;",SW+"SwiftAvatarActivity;")) {
            boolean v2=activity.endsWith("/SwiftAvatarActivity;");
            method(activity,"onCreate");
            calls(WRITE,CHECK,"Lx/a;->c(Landroid/app/Activity;[Ljava/lang/String;I)V");
            for (String name:List.of("onPause","onResume",v2 ? "setUpLoading$lambda-9$lambda-8$lambda-7"
                                                            : "setUpLoading$lambda-8$lambda-7$lambda-6")) {
                method(activity,name);
                calls(WRITE,CHECK);
            }
            method(activity,"onRequestPermissionsResult");
            assert code.get(0x88).getOpcode()==Opcode.ARRAY_LENGTH;
            assert ((TwoRegisterInstruction)code.get(0x88)).getRegisterB()==7;
            branch(0x8a,Opcode.IF_EQZ,0,0xa2);
            var read=(ThreeRegisterInstruction)code.get(0x8e);
            assert read.getOpcode()==Opcode.AGET && read.getRegisterB()==7 && read.getRegisterC()==(v2?6:5);
            branch(0x92,Opcode.IF_NEZ,5,0xa2);
            ref(0x9a,activity+"->setUpLoading(J)V");
            ref(v2?0xac:0xa2,"Landroid/app/Activity;->finish()V");
        }
        System.out.println("PASS signed Swift DEX: 10 storage checks, 3 request sites, grants, refusals, cancellations");
    }
    static void restore() {
        String wear=SW+"fragment/WearModeFragment;", fm="Landroidx/fragment/app/FragmentManager;";
        String fragment="Landroidx/fragment/app/Fragment;", guide=SW+"cover/CoverActivity;";
        method(guide,"onCreate");
        ref(0x20,fm+"->findFragmentById(I)"+fragment);
        assert ((NarrowLiteralInstruction)code.get(0x1a)).getNarrowLiteral()==
               ((NarrowLiteralInstruction)code.get(0x3e)).getNarrowLiteral();
        branch(0x28,Opcode.IF_NEZ,2,0x52);
        ref(0x38,COVER+"-><init>()V");
        assert code.get(0x52).getOpcode()==Opcode.RETURN_VOID;
        method(wear,"<init>","()V");
        ref(4,wear+"-><init>(Ljava/lang/String;)V");
        method(wear,"<init>","(Ljava/lang/String;)V");
        calls(fragment+"-><init>()V","dev.qph.swift.wearSource","Landroid/os/Bundle;->putString(",
              fragment+"->setArguments(",wear+"->vm$delegate:");
        method(wear,"qphSource");
        calls(fragment+"->getArguments()","dev.qph.swift.wearSource","Landroid/os/Bundle;->getString(",
              fragment+"->getActivity()",guide,"cover",wear+"->from:");
        branch(8,Opcode.IF_EQZ,0,0x1c);
        branch(0x18,Opcode.IF_NEZ,0,0x36);
        method(wear,"onViewCreated");
        ref(0xce,wear+"->qphSource()Ljava/lang/String;");
        method(wear,"onViewCreated$lambda-2");
        ref(0x94,wear+"->qphSource()Ljava/lang/String;");
        calls("cover",UTILS+"->launchV2Home(",SW+"extra/FragmentKt;->safePopBackStack(");
        method(SW+"SwiftActivity;","onCreate");
        ref(0xa8,"dev.qph.swift.home");
        ref(0xac,fm+"->findFragmentByTag(Ljava/lang/String;)"+fragment);
        ref(0xe0,fragment+"->isAdded()Z");
        branch(0xe8,Opcode.IF_NEZ,3,0x13c);
        ref(0x12a,"dev.qph.swift.home");
        calls(HOME+"->setEnterFunc(","Landroidx/fragment/app/FragmentTransaction;->replace(I"+fragment+"Ljava/lang/String;)",
              SW+"SwiftActivity;->getVm()",P+"register(",fm+"->addOnBackStackChangedListener(");
        System.out.println("PASS signed Swift DEX: restored guide, wear source, existing retail home and back stack");
    }
    static void picker(String owner,String name,boolean guide) {
        method(owner,name);
        int off=guide ? 6 : 0;
        branch(off+8,Opcode.IF_EQZ,0,off+0x40);
        branch(off+0x14,Opcode.IF_NEZ,0,off+0x40);
        branch(off+0x2c,Opcode.IF_NEZ,2,off+0x40);
        calls("Landroidx/fragment/app/Fragment;->isAdded(","Landroidx/fragment/app/Fragment;->isStateSaved(",
              "Landroidx/fragment/app/FragmentManager;->findFragmentByTag(",PICKER+"-><init>()V",DIALOG+"->showNow(");
        assert code.get(off+0x40).getOpcode()==Opcode.RETURN_VOID;
        absent("->startActivity(",P+"confirmHeight");
    }
    static void services() {
        method(SW+"utils/FitDataContract;","getHeight");
        ref(0,P+"fitnessHeight()I");
        method(SW+"utils/FitDataContract;","isFitnessSupported");
        ref(0,P+"hasHeightUi()Z");
        method(SW+"SwiftStateManager;","getHeightOversea");
        ref(0,P+"fitnessHeight()I");
        picker(HOME,"onViewCreated$lambda-12",false);
        picker(AVATAR,"onResume$lambda-6",false);
        for (int n:List.of(26,27)) picker(HOME,"showHeightConfirmDialog$lambda-30$lambda-29$lambda-"+n,true);
        method(PICKER,"<init>","()V");
        calls(DIALOG+"-><init>()V",PICKER+"->vm$delegate:");
        method(PICKER,"onCreateView");
        calls(P+"heightChoice()",SW+"SwiftStateManager;->getHeightOversea()");
        assert ((NarrowLiteralInstruction)code.get(0x98)).getNarrowLiteral()==100;
        assert ((NarrowLiteralInstruction)code.get(0x9c)).getNarrowLiteral()==250;
        assert ((NarrowLiteralInstruction)code.get(0x11c)).getNarrowLiteral()==175;
        method(PICKER,"onCreateView$lambda-5$lambda-2");
        calls(DIALOG+"->dismiss()");
        absent(P+"confirmHeight","->setHeight(","->setFitnessHeight(");
        method(PICKER,"onCreateView$lambda-5$lambda-4");
        ref(8,P+"confirmHeight(Ljava/lang/String;)I");
        branch(0x10,Opcode.IF_EQZ,0,0x3e);
        ref(0x14,SW+"JniFunc;->setHeight(I)V");
        ref(0x32,"Landroidx/lifecycle/s;->k(Ljava/lang/Object;)V");
        ref(0x38,DIALOG+"->dismiss()V");
        assert code.get(0x3e).getOpcode()==Opcode.RETURN_VOID;
        method(PICKER,"onDismiss");
        calls("Landroidx/fragment/app/Fragment;->getParentFragment(",SW+"extra/FragmentKt;->maskHide(",DIALOG+"->onDismiss(");
        for (String page:List.of(HOME,AVATAR)) {
            method(page,page.equals(HOME)?"updateFitnessHeight":"onResume");
            calls(P+"fitnessHeight()",SW+"data/SwiftVM;->getFitnessHeight(","Landroidx/lifecycle/s;->k(");
        }
        method(UTILS,"getPowerMode");
        ref(0,P+"powerMode()I");
        method(SW+"service/SwiftService;","onCreate");
        ref(0x7a,P+"observePower(Landroid/database/ContentObserver;)V");
        method(SW+"service/SwiftService;","onDestroy");
        ref(0x38,P+"releasePower(Landroid/database/ContentObserver;)V");
        System.out.println("PASS signed Swift DEX: 4 height entry points, confirmation, cancellation, power observer");
    }
    static void player(String owner,String name,int offset,String op,int register) {
        method(owner,name);
        int hook=op.equals("resume")?offset+6:offset-6;
        ref(offset,"Lcom/unity3d/player/UnityPlayer;->"+op+"()V");
        ref(hook,P+(op.equals("resume")?"previewResumed":"previewPaused")+"(Landroid/view/View;)V");
        for (int pos:new int[]{offset,hook}) {
            var call=(Instruction35c)code.get(pos);
            assert call.getRegisterCount()==1 && call.getRegisterC()==register;
        }
    }
    static void xr(String file) throws Exception {
        String panel=SW+"xr/VSTPanel;", utils=SW+"utils/SwiftUtils;", adapter=SW+"sdk/SwiftAdapter;",
               repo=SW+"data/SwiftRepo;", standalone=SW+"SwiftAvatarActivity;",
               check=utils+"->getCalibrationErrorCode()I", cal="Ldev/qph/swift/CalibrationActivity;",
               preview="Ldev/qph/swift/PreviewSession;", request="Ldev/qph/swift/CalibrationRequest;";
        var needed=new HashSet<>(List.of(check,utils+"->INSTANCE:"+utils,adapter+"->getAdapter()"+adapter,
                adapter+"->getSwiftCalibState()I",adapter+"->getFootPositionY()F",
                SW+"profile/SwiftV2Event;->report()V",
                SW+"profile/SwiftV2Event;->addEventParam(Ljava/lang/String;Ljava/lang/Object;)"+SW+"profile/SwiftV2Event;",
                panel+"->getInstance()"+panel,panel+"->showVST(I)V",
                panel+"->showVST(II)V",panel+"->hideVST(I)V"));
        var classes=new HashSet<String>();
        var sites=new TreeMap<String,Integer>();
        for (var c:dex.getClasses()) {
            assert classes.add(c.getType());
            if (!c.getType().startsWith(SW)) continue;
            if ((c.getAccessFlags()&1)!=0) {
                for (var f:c.getFields()) if ((f.getAccessFlags()&9)==9) needed.remove(f.toString());
                for (var m:c.getMethods()) if ((m.getAccessFlags()&1)==1 && m.getImplementation()!=null
                        && needed.remove(m.toString())) {
                    boolean factory=m.getName().equals("getInstance") || m.getName().equals("getAdapter");
                    assert factory==((m.getAccessFlags()&8)==8):m;
                }
            }
            for (var m:c.getMethods()) if (m.getImplementation()!=null)
                for (var ins:m.getImplementation().getInstructions()) if (ins instanceof ReferenceInstruction ref) {
                    String s=ref.getReference().toString();
                    assert !s.equals(UTILS+"->getFloorHeight()F");
                    for (String key:List.of("openCalibration","previewResumed","previewPaused","adjustFloor",
                                            "previewTips","resetPreviewTips","previewDifference"))
                        if (s.startsWith(P+key+"(")) sites.merge(key,1,Integer::sum);
                    assert !s.startsWith(cal) && !s.startsWith(preview);
                }
        }
        assert classes.size()==5670 && needed.isEmpty():needed;
        assert sites.equals(Map.of("openCalibration",2,"previewResumed",2,"previewPaused",5,"adjustFloor",1,
                                    "previewTips",2,"resetPreviewTips",2,"previewDifference",2)):sites;
        method(SW+"receiver/SwiftReceiver;","onReceive");
        ref(0x116,check);
        branch(0x11e,Opcode.IF_NEZ,0,0x29a);
        ref(0x122,P+"openCalibration(II)V");
        var pair=(Instruction35c)code.get(0x122);
        assert pair.getRegisterCount()==2 && pair.getRegisterC()==11 && pair.getRegisterD()==12;
        ref(0x284,check);
        branch(0x28c,Opcode.IF_NEZ,11,0x29a);
        ref(0x290,P+"openCalibration(I)V");
        var single=(Instruction35c)code.get(0x290);
        assert single.getRegisterCount()==1 && single.getRegisterC()==12;
        ref(0x29a,UTILS+"->launchHome(Landroid/content/Intent;)V");
        absent(panel+"->showVST(");
        method(UTILS,"getLaunchCalibrationIntent");
        ref(0x6a,P+"targetCalibration(Landroid/content/Intent;)V");
        method(UTILS,"startVST"); ref(0,P+"calibrationShown()V");
        method(UTILS,"stopVST"); ref(0,P+"calibrationClosed()V");
        method(panel,"showVST","(II)V"); ref(0x70,panel+"->showVST(I)V");
        method(panel,"showVST","(I)V");
        calls("android.intent.action.SCREEN_OFF",P+"register(",UTILS+"->startVST(",panel+"->registerPxrNs(",
              panel+"->init(",SW+"utils/FitDataContract;->getHeight(",panel+"->addView(");
        method(panel,"initStep");
        ref(0x9c,repo+"->setCalibrationResultCallback("+SW+"sdk/callback/ICalibrationResultCallback;)I");
        ref(0xa6,repo+"->startCalibrate()I");
        branch(0xb8,Opcode.IF_EQZ,8,0xcc);
        ref(0xbc,panel+"->showFailToast()V");
        ref(0xc2,panel+"->hideVST(I)V");
        method(panel,"hideVST");
        ref(0x104,repo+"->stopCalibrate()I");
        ref(0x13c,UTILS+"->stopVST()V");
        branch(0x174,Opcode.IF_NE,6,0x192);
        ref(0x17c,repo+"->getSwiftCalibState()I");
        branch(0x184,Opcode.IF_NE,6,0x192);
        ref(0x18c,UTILS+"->launchAvatar(I)V");
        method(panel,"registerPxrNs");
        calls(repo+"->addStatusChangedCallback(",repo+"->addBatteryChangedCallback(");
        method(panel,"unregisterPxrNs");
        calls(repo+"->removeStatusChangedCallback(",repo+"->removeBatteryChangedCallback(");
        for (int n:List.of(29,30)) {
            method(panel,"lambda$new$"+n);
            calls(panel+"->hideVST(I)V");
            absent("Landroid/util/Log;");
        }
        method(panel,"addView"); ref(0,P+"attachPanel(Landroid/view/View;I)V");
        method(panel,"removeView"); ref(0,P+"detachPanel(Landroid/view/View;)V");
        method(SW+"xr/VSTPanel$5;","run");
        ref(0,P+"xrPitch()D");
        branch(0xc,Opcode.IF_NEZ,2,0x40);
        ref(0x34,SW+"xr/VSTPanel$OnDegreeChangedCallback;->onDegreeChanged(D)V");
        method(SW+"xr/VSTPanel$1;","onDegreeChanged");
        calls(panel+"->access$000(", "Landroid/os/Handler;->post(", panel+"->access$102(");
        absent("Landroid/util/Log;");
        method(panel,"isHeadDown");
        assert Double.longBitsToDouble(((WideLiteralInstruction)code.get(0)).getWideLiteral())==180;
        assert Double.longBitsToDouble(((WideLiteralInstruction)code.get(0x12)).getWideLiteral())==330;
        player(standalone,"onResume",0x28,"resume",0);
        player(standalone,"onDestroy",0x2e,"destroy",0);
        method(standalone,"onPause");
        ref(6,standalone+"->mUnityPlayer:Lcom/unity3d/player/UnityPlayer;");
        ref(0xa,P+"previewPaused(Landroid/view/View;)V");
        calls(P+"previewPaused(",WRITE,CHECK,"Lcom/unity3d/player/UnityPlayer;->pause(","Landroid/app/Activity;->finish(");
        player(AVATAR,"onResume",0x66,"resume",0);
        player(AVATAR,"onPause",0x28,"pause",0);
        player(AVATAR,"onHiddenChanged",0x30,"pause",3);
        player(AVATAR,"onDestroy",0x22,"quit",2);
        for (boolean home:new boolean[]{true,false}) {
            String owner=home?AVATAR:standalone, strings=SW+"v2/R$string;->swift2_";
            method(owner,home?"onCreateView$lambda-4$lambda-2$lambda-1":"setUpLoading$lambda-9$lambda-8$lambda-7");
            calls(owner+"->mUnityPlayer:",P+"resetPreviewTips(",UTILS+"->getWearMode(",
                    strings+"avatar_show_message_1:",strings+"adjust_floor_message:",
                    strings+"avatar_show_message_2:",strings+"avatar_show_message_4:",strings+"avatar_show_message_3:",
                    "Landroid/widget/TextView;->setText(","height_avatar_floor","package_name",P+"previewTips(");
            absent("footPosition = ","floorHeight = ","->getFootPositionY(","height_diff","is_abnormal");
            int end=home?0x160:0x1cc;
            Instruction skip=code.get(home?0x90:0x114);
            assert skip.getOpcode()==Opcode.GOTO_16 && (home?0x90:0x114)+2*((OffsetInstruction)skip).getCodeOffset()==end;
            assert code.get(end).getOpcode()==Opcode.RETURN_VOID;
            if (home) {
                branch(0xa8,Opcode.IF_NEZ,7,0xb0);
                ref(0xac,strings+"adjust_floor_or_height_message:I");
            }
            var bind=(Instruction35c)code.get(end-6);
            assert bind.getRegisterCount()==4 && bind.getRegisterC()==5 && bind.getRegisterD()==4 &&
                    bind.getRegisterE()==6 && bind.getRegisterF()==(home?8:9);
            method(owner,home?"onCreateView$lambda-4$lambda-3":"setUpLoading$lambda-9$lambda-8$lambda-7$lambda-6");
            calls("click_avatar_set_floor",owner+"->mUnityPlayer:",P+"previewDifference(","height_diff","package_name",
                    SW+"profile/SwiftV2Event;->report()",UTILS+"->launchAdjustFloorHeight(");
            assert code.get(0x34).getOpcode()==Opcode.CMPL_FLOAT;
            branch(0x38,Opcode.IF_NEZ,1,0x58);
            ref(0x76,UTILS+"->launchAdjustFloorHeight(Landroid/content/Context;)V");
            absent("->getFootPositionY(");
        }
        method(UTILS,"launchAdjustFloorHeight"); ref(0,P+"adjustFloor(Landroid/content/Context;)V");
        try (var apk=new ZipFile(file); var stream=new BufferedInputStream(apk.getInputStream(apk.getEntry("classes2.dex")))) {
            dex=DexBackedDexFile.fromInputStream(Opcodes.forApi(29),stream);
        }
        for (var c:dex.getClasses()) {
            assert classes.add(c.getType()) && !c.getType().startsWith(SW);
            for (var m:c.getMethods()) if (m.getImplementation()!=null)
                for (var i:m.getImplementation().getInstructions()) if (i instanceof ReferenceInstruction r) {
                    String s=r.getReference().toString();
                    if (s.startsWith(cal+"->launch(")) assert m.getName().equals("openCalibration");
                    if (s.startsWith(panel+"->showVST(")) assert c.getType().equals(request);
                    if (c.getType().startsWith("Ldev/qph/swift/PreviewSession"))
                        assert !s.contains("->startActivity(") && !s.contains("->requestPermissions(");
                    assert !s.contains("->setOnLongClickListener(");
                }
        }
        method(cal,"onCreate");
        calls("Ldev/qph/swift/CalibrationRequest$Queue;->consume(",cal+"->connected(",cal+"->setContentView(");
        method(cal,"connected"); calls(check);
        method(cal,"lambda$ready$3$dev-qph-swift-CalibrationActivity");
        calls(cal+"->connected(",panel+"->getInstance(",request+"->show(");
        method(request,"show");
        calls(panel+"->showVST(II)V",panel+"->showVST(I)V");
        method(preview,"valid");
        calls("Landroid/view/View;->hasWindowFocus(","Landroid/view/View;->isShown(",
            "Landroid/view/View;->getGlobalVisibleRect(",WRITE,"Landroid/app/Activity;->checkSelfPermission(",
            adapter+"->getAdapter(",adapter+"->getSwiftCalibState(",check);
        branch(0x74,Opcode.IF_NEZ,2,0xa0);
        assert ((NarrowLiteralInstruction)code.get(0x88)).getNarrowLiteral()==1;
        branch(0x8a,Opcode.IF_NE,2,0xa0);
        branch(0x9a,Opcode.IF_NEZ,2,0xa0);
        method(preview,"run"); calls(preview+"->valid(","qphposes","Ljava/lang/System;->loadLibrary(",preview+"->acquire(");
        String floor="Ldev/qph/swift/PreviewFloor;", source="Ldev/qph/swift/PreviewFloor$Source;->readFloor([F)J";
        method(preview,"readFloor"); calls(preview+"->peekFloor(J[F)J");
        method(preview,"stop"); calls(preview+"->release(",floor+"->refresh(");
        method(preview,"difference"); calls(preview+"->valid(",floor+"->difference(");
        method(floor,"difference"); calls(source,adapter+"->getFootPositionY(",source);
        absent("->getFloorHeight(","->acquire(","->sample(","->getSystemProperties(");
        System.out.println("PASS signed Swift DEX: 2 stock preview messages and 2 settings clicks share read-only floor");
        method("Ldev/qph/swift/Platform;","adjustFloor");
        calls("com.oculus.action.SETTINGS","com.oculus.panelapp.settings.SettingsActivity","uri",
              "/boundary?setting=boundary_adjust_floor","Landroid/content/Context;->startActivity(",
              "android.settings.SETTINGS","com.oculus.vrshell","com.oculus.intent.category.2D");
        absent("GUARDIAN_ADJUST_SETUP","com.pvr.seethrough.setting","->sendBroadcast(");
        String reconnect="Ldev/qph/swift/DkReconnectService;", peripheral="Ldev/qph/swift/Peripheral;";
        method("Ldev/qph/swift/DkReconnectService$ResumeReceiver;","onReceive");
        calls("android.intent.action.BOOT_COMPLETED","android.intent.action.MY_PACKAGE_REPLACED",
              P+"dk()",peripheral+"->wantsBackground()",reconnect+"->sync(");
        absent("->createBond(","->startActivity(","->requestPermissions(");
        method(reconnect,"onStartCommand");
        calls(P+"dk()",peripheral+"->wantsBackground()","Landroid/app/NotificationManager;->createNotificationChannel(",
              reconnect+"->startForeground(",peripheral+"->resumeBackground()");
        absent("->createBond(","->startActivity(","->requestPermissions(");
        method(peripheral,"stopped"); calls(peripheral+"->stopScan(",peripheral+"->optedIn(",peripheral+"->suspend(");
        method("Ldev/qph/swift/Platform;","onActivityStopped");
        calls("com.pvr.swift.MainV1Activity",peripheral+"->stopped()");
        method("Ldev/qph/swift/DkGatt$Link;","onCharacteristicChanged",
               "(Landroid/bluetooth/BluetoothGatt;Landroid/bluetooth/BluetoothGattCharacteristic;[B)V");
        calls("Ldev/qph/swift/DkImu;->accept(","Ldev/qph/swift/DkCadence;->observe(",
              "Ldev/qph/swift/DkCaptureStats;->sample(", "Ldev/qph/swift/DkClockStats;->observe(",
              "Ldev/qph/swift/DkGatt$Listener;->sample(");
        method(peripheral,"calibration");
        calls("Ldev/qph/swift/DkFactory;->decode(");
        absent("->putString(","->putFloat(","->sendBroadcast(","->send(");
        method("Ldev/qph/swift/DkGatt$Link;","reportWindow");
        calls("Ldev/qph/swift/DkStreamStats;->report(","Ldev/qph/swift/DkImu;->report(",
              "Ldev/qph/swift/DkCadence;->report(","Ldev/qph/swift/DkClockStats;->report(",
              "Ldev/qph/swift/DkCaptureStats;->report(");
        method("Ldev/qph/swift/DkClockStats;","observe");
        calls("Ldev/qph/swift/DkClock;->fit(");
        absent("->putString(","->putFloat(","->sendBroadcast(","->send(");
        method("Ldev/qph/swift/DkVrService;","report");
        calls(peripheral+"->streamState()",peripheral+"->streamSamples()","Landroid/os/Messenger;->send(");
        System.out.println("PASS signed Swift DEX: private boot recovery, V1 stop, validated IMU delivery and VR counters");
        System.out.println("PASS signed Swift DEX: private calibration, SDK gate and callbacks, 2 preview starts, 5 stops and floor buttons");
    }
    static void ref(int offset,String target) {
        var actual=((ReferenceInstruction)code.get(offset)).getReference().toString();
        assert actual.equals(target):actual;
    }
    // Follow actual DEX calls and D8's generated Runnable/Consumer bodies. This
    // checks that packaged declarations are used, including across lambdas.
    static boolean reachable(Map<String,Method> methods,String entry,String target) {
        assert methods.containsKey(entry):entry;
        var pending=new ArrayDeque<String>();
        var seen=new HashSet<String>();
        pending.add(entry);
        while (!pending.isEmpty()) {
            String name=pending.remove();
            if (!seen.add(name)) continue;
            Method current=methods.get(name);
            if (current==null || current.getImplementation()==null) continue;
            for (var instruction:current.getImplementation().getInstructions()) {
                if (!(instruction instanceof ReferenceInstruction ref)) continue;
                if (ref.getReference() instanceof MethodReference call &&
                        instruction.getOpcode().name().startsWith("INVOKE_")) {
                    String called=call.toString();
                    if (called.equals(target)) return true;
                    if (methods.containsKey(called)) pending.add(called);
                }
                if (instruction.getOpcode()==Opcode.NEW_INSTANCE &&
                        ref.getReference() instanceof TypeReference type &&
                        type.getType().contains("$$ExternalSyntheticLambda")) {
                    for (Method candidate:methods.values())
                        if (candidate.getDefiningClass().equals(type.getType())) pending.add(candidate.toString());
                }
            }
        }
        return false;
    }
    static void dkBindings() {
        String q="Ldev/qph/swift/", activity=q+"DkCalibrationActivity;", ui=q+"DkCalibrationUi;",
                views=q+"CalibrationViews;", video=q+"CalibrationVideo;", parameters=q+"DkConnectionParameters;";
        var methods=new HashMap<String,Method>();
        var classes=new HashSet<String>();
        for (var cls:dex.getClasses()) {
            assert classes.add(cls.getType());
            for (Method m:cls.getMethods()) assert methods.put(m.toString(),m)==null:m;
        }
        assert classes.containsAll(List.of(activity,video,parameters)):classes;
        String session=activity+"->runSession(J)Z", head=activity+"->locateHead(JJ)[B";
        for (String declaration:List.of(session,head)) {
            Method m=methods.get(declaration);
            assert m!=null && m.getImplementation()==null && (m.getAccessFlags()&0x100)!=0:declaration;
            assert ((m.getAccessFlags()&8)!=0)==declaration.equals(head):declaration;
        }
        assert methods.values().stream().filter(m->m.getDefiningClass().equals(activity) &&
                (m.getName().equals("runSession") || m.getName().equals("locateHead"))).count()==2;
        String launch=activity+"->launch(Landroid/view/View;Ljava/lang/Runnable;Ljava/lang/Runnable;Ljava/lang/Runnable;)Z";
        for (String[] edge:List.of(
                new String[]{P+"bindDkImage(Landroid/widget/ImageView;Ljava/lang/String;I)V",
                        q+"DkIdentify;->bind(Landroid/widget/ImageView;Ljava/lang/String;)V"},
                new String[]{q+"Peripheral;->shortPress(Landroid/bluetooth/BluetoothDevice;)V",
                        q+"DkIdentify;->show(Ljava/lang/String;)Z"},
                new String[]{q+"DkIdentify;->show(Ljava/lang/String;)Z",
                        "Landroid/view/ViewOverlay;->add(Landroid/graphics/drawable/Drawable;)V"},
                new String[]{q+"DkGatt$Link;->button([B)V",
                        q+"DkGatt$Listener;->shortPress(Landroid/bluetooth/BluetoothDevice;)V"},
                new String[]{launch,"Landroid/app/Application;->startActivity(Landroid/content/Intent;)V"},
                new String[]{activity+"->onResume()V",session},
                new String[]{activity+"->requestHead(JLjava/util/function/Consumer;)V",head},
                new String[]{q+"Peripheral;->sample(Landroid/bluetooth/BluetoothDevice;I"+q+"DkImu$Sample;J)V",
                        q+"DkPipeline$HeadSource;->request(JLjava/util/function/Consumer;)V"},
                new String[]{q+"DkWindowHead;->request(JLjava/util/function/Consumer;)V",q+"DkWindowHead;->locateHead(JJ)[B"},
                new String[]{q+"DkWindowHead;->open(Landroid/app/Activity;)"+q+"DkWindowHead;",
                        q+"DkWindowHead;->runSession(Landroid/app/Activity;J)V"},
                new String[]{views+"->capture(ILandroid/view/View;)V",video+"->prepare(Landroid/view/View;)V"},
                new String[]{views+"->dispose()V",video+"->dispose(Landroid/view/View;)V"},
                new String[]{q+"DkGatt$Link;->send()V",parameters+"->request(Ljava/lang/Object;ILjava/util/function/IntPredicate;)"+q+"DkConnectionParameters$Result;"}))
            assert reachable(methods,edge[0],edge[1]):Arrays.toString(edge);
        assert !reachable(methods,q+"Platform;->showDkCalibrationDialog(Ljava/lang/Object;Landroid/app/Dialog;)V",launch):
                "V1 calibration must stay in the stock app window";
        assert reachable(methods,activity+"->onResume()V","Ljava/lang/System;->loadLibrary(Ljava/lang/String;)V");
        method(activity,"lambda$onResume$5$dev-qph-swift-DkCalibrationActivity");
        calls("qph_calibration","Ljava/lang/System;->loadLibrary(Ljava/lang/String;)V",session);
        method(ui,"show"); calls("Landroid/app/Dialog;->setOnDismissListener","Landroid/app/Dialog;->show");
        method(ui,"prepare"); calls(q+"Peripheral;->prepareCalibration(Landroid/app/Activity;Ljava/util/function/Consumer;)V");
        System.out.println("PASS signed Swift DEX: normal V1 window, headless pose sampling, video capture and connection parameter requests");
    }
    static void calls(String... targets) {
        int next=0;
        for (var i:code.values()) if (i instanceof ReferenceInstruction ref) {
            String s=ref.getReference().toString();
            if (s.contains("->unBond(") || s.contains("->setSwiftVersion(") || s.contains("SwiftToggleV2Opt;->start"))
                throw new AssertionError("Unexpected transport change "+s);
            if (next<targets.length && s.startsWith(targets[next])) next++;
        }
        assert next==targets.length:targets[next];
    }
    static void branch(int offset,Opcode op,int register,int target) {
        var ins=code.get(offset);
        assert ins.getOpcode()==op && ((OneRegisterInstruction)ins).getRegisterA()==register;
        assert offset+2*((OffsetInstruction)ins).getCodeOffset()==target && code.containsKey(target);
    }
    static void gate(int offset,int register) {
        ref(offset,P+"supportsUi(I)Z");
        var ins=(Instruction35c)code.get(offset);
        assert ins.getOpcode()==Opcode.INVOKE_STATIC && ins.getRegisterCount()==1 && ins.getRegisterC()==register;
    }
    static void menu(String cls,String name,int offset,int fragment,int choice) {
        method(cls,name);
        calls("Landroidx/fragment/app/Fragment;->getActivity()",P+"switchUi(");
        var get=(Instruction35c)code.get(offset-(choice==5?8:10));
        assert get.getRegisterC()==fragment && get.getRegisterCount()==1;
        var switcher=(Instruction35c)code.get(offset);
        ref(offset,P+"switchUi(Landroid/app/Activity;I)V");
        assert switcher.getRegisterCount()==2 && switcher.getRegisterC()==0 && switcher.getRegisterD()==choice;
        assert code.get(offset+6).getOpcode()==Opcode.RETURN_VOID;
        if (choice==1) assert ((NarrowLiteralInstruction)code.get(offset-2)).getNarrowLiteral()==1;
    }
    public static void main(String[] args) throws Exception {
        try (var apk=new ZipFile(args[0]); var stream=new BufferedInputStream(apk.getInputStream(apk.getEntry("classes.dex")))) {
            dex=DexBackedDexFile.fromInputStream(Opcodes.forApi(29),stream);
        }
        String holder=SW+"adapter/TrackerAdapter$TrackerViewHolder;";
        String model=SW+"model/Tracker;", device="Lcom/pvr/btperipheral/api/PeripheralDevice;";
        method(holder,"bind","("+model+")V");
        ref(0xae,"Landroid/widget/ImageButton;->setOnClickListener(Landroid/view/View$OnClickListener;)V");
        ref(0xb4,holder+"->mImage:Landroid/widget/ImageView;");
        var image=(TwoRegisterInstruction)code.get(0xb4);
        assert image.getRegisterA()==0 && image.getRegisterB()==3;
        ref(0xb8,model+"->getDevice()"+device);
        assert ((Instruction35c)code.get(0xb8)).getRegisterC()==4;
        assert code.get(0xbe).getOpcode()==Opcode.MOVE_RESULT_OBJECT;
        assert ((OneRegisterInstruction)code.get(0xbe)).getRegisterA()==1;
        assert ((OneRegisterInstruction)code.get(0xc0)).getRegisterA()==2;
        assert ((NarrowLiteralInstruction)code.get(0xc0)).getNarrowLiteral()==0;
        branch(0xc2,Opcode.IF_EQZ,1,0xca);
        ref(0xc6,device+"->d:Ljava/lang/String;");
        var addr=(TwoRegisterInstruction)code.get(0xc6);
        assert addr.getRegisterA()==2 && addr.getRegisterB()==1;
        ref(0xca,model+"->getDeviceConnectStatus()I");
        assert code.get(0xd0).getOpcode()==Opcode.MOVE_RESULT;
        assert ((OneRegisterInstruction)code.get(0xd0)).getRegisterA()==1;
        ref(0xd2,P+"bindDkImage(Landroid/widget/ImageView;Ljava/lang/String;I)V");
        var bind=(Instruction35c)code.get(0xd2);
        assert bind.getOpcode()==Opcode.INVOKE_STATIC && bind.getRegisterCount()==3 &&
                bind.getRegisterC()==0 && bind.getRegisterD()==2 && bind.getRegisterE()==1;
        assert code.get(0xd8).getOpcode()==Opcode.RETURN_VOID;
        System.out.println("PASS signed Swift DEX: V1 icon, nullable device, card state and unchanged info click");
        method(SW+"util/CalibrateManager;","startCalibrate","(I)V");
        calls(P+"startDkCalibration(Ljava/lang/Object;I)V");
        method(SW+"util/CalibrateManager;","qph$startFlow","(I)V");
        calls("Lcom/pvr/swift/viewmodel/SwiftViewModel;->setCalibImuDataNotifyState(I)V",
              SW+"util/CalibrateManager;->showCalibrateDialog()");
        method(SW+"util/CalibrateManager;","finishCalibrate","(ZZ)V");
        calls(SW+"util/CalibrateManager;->unregisterDisconnectReceiver()", P+"finishDkCalibration(Ljava/lang/Object;)V",
              SW+"viewmodel/SwiftViewModel;->setCalibrateState(I)I");
        System.out.println("PASS signed Swift DEX: V1 calibration demand and original finish path");
        method(SW+"util/RomUtils;","getPUIVersion");
        ref(0,P+"puiVersion()Ljava/lang/String;");
        method("Lcom/pvr/common/CommonUtils;","getPUIVersion");
        ref(0,P+"puiVersion()Ljava/lang/String;");
        method("Lcom/pvr/common/CommonUtils;","getInternalVersion");
        ref(0,P+"internalVersion()Ljava/lang/String;");
        method(SW+"MainActivity;","onCreate");
        gate(0x1a,0);
        gate(0x28,2);
        branch(0x24,Opcode.IF_NEZ,1,0x78);
        branch(0x30,Opcode.IF_NEZ,10,0x78);
        calls(SW+"util/ControllerUpgradeManager;->checkControllerState",P+"homeVersion()",
              SW+"MainActivityKt;->injectDependencyFragment",UTILS+"->launchV2Home",UTILS+"->launchV1Home");
        method(UTILS,"tryStartPrefixPage");
        calls(UTILS+"->checkPrivacyAuthorized",UTILS+"->shouldStartCoverPage");
        method(COVER,"<init>");
        ref(0xe,P+"coverVersion()I");
        method(COVER,"onCreateView");
        gate(0x18,12);
        gate(0x22,1);
        assert ((NarrowLiteralInstruction)code.get(0x16)).getNarrowLiteral()==2;
        assert ((OneRegisterInstruction)code.get(0x1e)).getRegisterA()==0;
        branch(0x30,Opcode.IF_NEZ,0,0x118); // skip the system update layout
        branch(0x2b8,Opcode.IF_NEZ,0,0x2e4); // skip the 5.9.0 upgrade dialog handler
        branch(0x2e8,Opcode.IF_NE,11,0x316); // neutral guide skips the hardware switch
        assert ((TwoRegisterInstruction)code.get(0x2e8)).getRegisterB()==1;
        ref(0x326,"Lo8/e;-><init>(Z"+COVER+")V");
        method("Lo8/e;","onClick");
        ref(0x18,COVER+"->o(Z"+COVER+"Landroid/view/View;)V");
        method(COVER,"o");
        calls(COVER+"->onCreateView$lambda-9(");
        method(COVER,"onCreateView$lambda-9");
        calls(SW+"SwiftStateManager;->setStartCover(",SW+"SwiftStateManager;->setStartCoverUpgrade(",
              P+"chooseRetail()",SW+"fragment/WearModeFragment;-><init>",SW+"ex/FragmentKt;->safeReplace(");
        method(SW+"fragment/WearModeFragment;","onViewCreated$lambda-2");
        calls(UTILS+"->launchV2Home");
        method(SW+"SwiftActivity;","onCreate");
        ref(0x7e,P+"homeVersion()I");
        branch(0x88,Opcode.IF_EQ,12,0x9c);
        method(SW+"cover/CoverFragment$onCreateView$4$1;","start");
        calls(SW+"SwiftStateManager;->setStartCover(",SW+"SwiftStateManager;->setStartCoverUpgrade(",
              P+"chooseDeveloper()",UTILS+"->launchV1Home");
        menu(SETTINGS,"showVersionTogglePopup$lambda-1",0x7e,1,5);
        menu(RETAIL,"showVersionTogglePopup$lambda-52",0x74,2,5);
        menu(SW+"fragment/BluetoothSwitchFragment$Companion;","setToggleVersionOnClicked$lambda-0",0xa,1,1);
        method(SW+"sdk/SwiftImpl;","isVersionSupported");
        ref(0,P+"supports(I)Z");
        method(SW+"sdk/SwiftImpl;","getSwiftVersion");
        ref(0,P+"transport()I");
        method(SW+"sdk/SwiftImpl;","startPair");
        calls(SW+"sdk/JniWrapper;->startPairWithLimit(");
        System.out.println("PASS signed Swift DEX: privacy, system update branches, native wear page, menus, real transport");
        storage();
        services();
        restore();
        xr(args[0]);
        dkBindings();
    }
}
