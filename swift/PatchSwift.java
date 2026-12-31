import java.io.File;
import java.util.*;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.MutableMethodImplementation;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.formats.Instruction35c;
import org.jf.dexlib2.iface.instruction.formats.Instruction21c;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.immutable.*;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.immutable.reference.ImmutableFieldReference;
import org.jf.dexlib2.writer.io.FileDataStore;
import org.jf.dexlib2.writer.pool.DexPool;

/** Port the platform calls of the supplied Swift 2.0.5. Keep UI and JNI implementations. */
public final class PatchSwift {
    static final String BRIDGE="Ldev/qph/swift/Platform;", APP="Landroid/app/Application;",
        SW="Lcom/pvr/swift/", BT="Landroid/bluetooth/BluetoothAdapter;", STR="Ljava/lang/String;";
    static final String PERIPHERAL="Lcom/pvr/btperipheral/api/c;";
    static final String UTILS=SW+"utils/Utils;", SDK_UTILS=SW+"sdk/compat/Utils;",
        MANAGER="Lcom/pico/api/app/AppManager;", COMPONENT="Landroid/content/ComponentName;";
    static final String COMMON="Lcom/pvr/common/CommonUtils;", ROM=SW+"util/RomUtils;",
        MAIN=SW+"MainActivity;", RETAIL=SW+"SwiftActivity;", COVER=SW+"cover/CoverFragment;",
        V1_SETTINGS=SW+"fragment/SettingFragment;", V2_SETTINGS=SW+"fragment/SwiftSettingFragment;",
        REPO=SW+"data/SwiftRepo;", ADAPTER=SW+"sdk/SwiftAdapter;", STATE=SW+"SwiftStateManager;",
        BT_SWITCH=SW+"fragment/BluetoothSwitchFragment$Companion;";
    static int configClients, managerLookups;
    static final Map<String,Integer> edits=new TreeMap<>();

    static BuilderInstruction35c invoke(Opcode op, String cls, String name, String result,
                                        List<String> params, int... regs) {
        if (regs.length!=params.size()+(op==Opcode.INVOKE_STATIC ? 0 : 1) || regs.length>5)
            throw new IllegalArgumentException(name);
        int[] r=Arrays.copyOf(regs,5);
        return new BuilderInstruction35c(op,regs.length,r[0],r[1],r[2],r[3],r[4],
                new ImmutableMethodReference(cls,name,params,result));
    }
    static BuilderInstruction35c call(String name, String result, List<String> args, int... regs) {
        edits.merge(name,1,Integer::sum);
        return invoke(Opcode.INVOKE_STATIC,BRIDGE,name,result,args,regs);
    }
    static Method with(Method m, MethodImplementation code) {
        return new ImmutableMethod(m.getDefiningClass(),m.getName(),m.getParameters(),m.getReturnType(),
            m.getAccessFlags(),m.getAnnotations(),m.getHiddenApiRestrictions(),code);
    }
    static Method forward(Method m,String name) {
        boolean object=m.getReturnType().startsWith("L");
        boolean isStatic=AccessFlags.STATIC.isSet(m.getAccessFlags());
        List<String> args=new ArrayList<>();
        m.getParameterTypes().forEach(t->args.add(t.toString()));
        int count=args.size()+(isStatic?0:1);
        var code=new MutableMethodImplementation(Math.max(count,1));
        int[] registers=new int[args.size()];
        for (int i=0;i<args.size();i++) {
            if (Set.of("J","D").contains(args.get(i))) throw new IllegalArgumentException(name);
            registers[i]=i+(isStatic?0:1);
        }
        code.addInstruction(call(name,m.getReturnType(),args,registers));
        if (m.getReturnType().equals("V")) {
            code.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
            return with(m,code);
        }
        code.addInstruction(new BuilderInstruction11x(object?Opcode.MOVE_RESULT_OBJECT:Opcode.MOVE_RESULT,0));
        // checkPrivacyAuthorized and the cover page read Utils.app directly after <clinit>.
        // Preserve the field write performed by all three original app() accessors.
        if (name.equals("app")) {
            code.addInstruction(new BuilderInstruction21c(Opcode.SPUT_OBJECT,0,
                new ImmutableFieldReference(m.getDefiningClass(),"app",APP)));
        }
        code.addInstruction(new BuilderInstruction11x(object?Opcode.RETURN_OBJECT:Opcode.RETURN,0));
        return with(m,code);
    }
    static void switchFromFragment(MutableMethodImplementation code,int start,int fragment,boolean shortcut) {
        // getActivity() returns FragmentActivity, which may be null after a detach.
        code.replaceInstruction(start,new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,1,fragment,0,0,0,0,
                new ImmutableMethodReference("Landroidx/fragment/app/Fragment;","getActivity",
                        List.of(),"Landroidx/fragment/app/FragmentActivity;")));
        for (int j=code.getInstructions().size()-1;j>start;j--) code.removeInstruction(j);
        code.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT,0));
        if (shortcut) code.addInstruction(new BuilderInstruction11n(Opcode.CONST_4,1,1));
        code.addInstruction(call("switchUi","V",List.of("Landroid/app/Activity;","I"),0,shortcut?1:5));
        code.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
    }
    // Keep the stock popup, click debounce and dismissal. Its original tail calls
    // the PICO transport switch, which can unbond trackers before the switch fails.
    static Method pageSelection(Method m) {
        boolean v1=m.getDefiningClass().equals(V1_SETTINGS);
        String signature=(v1 ? V1_SETTINGS+"->showVersionTogglePopup$lambda-1("+V1_SETTINGS+REPO
                : V2_SETTINGS+"->showVersionTogglePopup$lambda-52("+V2_SETTINGS)
                +"Landroid/widget/AdapterView;Landroid/view/View;IJ)V";
        var code=new MutableMethodImplementation(m.getImplementation());
        var insns=code.getInstructions();
        if (!m.toString().equals(signature) || !AccessFlags.STATIC.isSet(m.getAccessFlags()) ||
                code.getRegisterCount()!=8 || !code.getTryBlocks().isEmpty())
            throw new IllegalStateException("Unexpected version menu "+m);
        int first=-1;
        for (int i=0;i<insns.size();i++) {
            if (insns.get(i) instanceof Instruction35c ins &&
                    ins.getReference().toString().equals("Landroid/widget/PopupWindow;->dismiss()V")) {
                if (first!=-1) throw new IllegalStateException("More than one popup dismissal");
                first=i+1;
            }
        }
        if (first<=0 || !(insns.get(first-2) instanceof BuilderInstruction21t branch)
                || branch.getOpcode()!=Opcode.IF_EQZ || branch.getTarget().getLocation().getIndex()!=first)
            throw new IllegalStateException("Unexpected version popup branch");
        // Preserve the branch target of the original null-popup path.
        switchFromFragment(code,first,v1?1:2,false);
        return with(m,code);
    }
    static Method adapt(Method m) {
        m=PatchSwiftDkCalibration.adapt(m);
        var impl=m.getImplementation();
        if (impl==null) return m;
        String c=m.getDefiningClass(), n=m.getName();
        if (m.toString().equals(SW+"adapter/TrackerAdapter$TrackerViewHolder;->bind(Lcom/pvr/swift/model/Tracker;)V")) {
            // Hook the normal return after all stock card fields and click
            // listeners are set. The device can be null on an empty card.
            var code=new MutableMethodImplementation(impl);
            var ins=code.getInstructions();
            int end=-1;
            for (int i=0;i<ins.size();i++) if (ins.get(i).getOpcode()==Opcode.RETURN_VOID) {
                if (end!=-1) throw new IllegalStateException("Ambiguous DK card return");
                end=i;
            }
            if (code.getRegisterCount()!=5 || end<1 || !(ins.get(end-1) instanceof Instruction35c click)
                    || !click.getReference().toString().endsWith("->setOnClickListener(Landroid/view/View$OnClickListener;)V"))
                throw new IllegalStateException("Unexpected DK card binding");
            String image="Landroid/widget/ImageView;", tracker=SW+"model/Tracker;",
                    device="Lcom/pvr/btperipheral/api/PeripheralDevice;";
            code.addInstruction(end++,new BuilderInstruction22c(Opcode.IGET_OBJECT,0,3,
                    new ImmutableFieldReference(c,"mImage",image)));
            code.addInstruction(end++,invoke(Opcode.INVOKE_VIRTUAL,tracker,"getDevice",device,List.of(),4));
            code.addInstruction(end++,new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT,1));
            code.addInstruction(end++,new BuilderInstruction11n(Opcode.CONST_4,2,0));
            code.addInstruction(end,invoke(Opcode.INVOKE_VIRTUAL,tracker,"getDeviceConnectStatus","I",List.of(),4));
            var status=code.newLabelForIndex(end);
            code.addInstruction(end++,new BuilderInstruction21t(Opcode.IF_EQZ,1,status));
            code.addInstruction(end++,new BuilderInstruction22c(Opcode.IGET_OBJECT,2,1,
                    new ImmutableFieldReference(device,"d",STR)));
            code.addInstruction(++end,new BuilderInstruction11x(Opcode.MOVE_RESULT,1));
            code.addInstruction(++end,call("bindDkImage","V",List.of(image,STR,"I"),0,2,1));
            return with(m,code);
        }
        if (c.equals(SW+"util/CalibrateManager;") && n.equals("finishCalibrate")) {
            if (!m.toString().endsWith("->finishCalibrate(ZZ)V"))
                throw new IllegalStateException("Unexpected DK calibration completion");
            var code=new MutableMethodImplementation(impl);
            var insns=code.getInstructions();
            int point=-1;
            for (int i=0;i<insns.size();++i)
                if (insns.get(i) instanceof Instruction35c invoke &&
                        invoke.getReference().toString().equals(c+"->unregisterDisconnectReceiver()V")) {
                    if (point!=-1) throw new IllegalStateException("Ambiguous DK cleanup");
                    point=i+1;
                }
            if (point<0) throw new IllegalStateException("Missing DK cleanup");
            code.addInstruction(point,call("finishDkCalibration","V",List.of("Ljava/lang/Object;"),
                    code.getRegisterCount()-3));
            return with(m,code);
        }
        m=PatchSwiftCalibration.adapt(m);
        m=PatchSwiftFloor.adapt(m);
        m=PatchSwiftRestore.adapt(m);
        Method avatar=PatchSwiftAvatar.adapt(m);
        if (avatar!=null) m=avatar;
        impl=m.getImplementation();
        Method fit=PatchSwiftFit.adapt(m);
        if (fit!=null) return fit;
        boolean utils=c.equals(UTILS)||c.equals(SDK_UTILS);
        if ((c.equals(ROM)||c.equals(COMMON)) && n.equals("getPUIVersion")) return forward(m,"puiVersion");
        if (c.equals(COMMON) && n.equals("getInternalVersion")) return forward(m,"internalVersion");
        boolean settings=c.equals(V1_SETTINGS)||c.equals(V2_SETTINGS);
        if (settings && n.startsWith("showVersionTogglePopup$lambda-") &&
                m.getParameterTypes().contains("Landroid/widget/AdapterView;")) return pageSelection(m);
        if (c.equals(BT_SWITCH) && n.equals("setToggleVersionOnClicked$lambda-0")) {
            var code=new MutableMethodImplementation(impl);
            if (!AccessFlags.STATIC.isSet(m.getAccessFlags()) || code.getRegisterCount()!=4 ||
                    m.getParameterTypes().size()!=4 || !m.getParameterTypes().get(1).toString().equals(
                        "Landroidx/fragment/app/Fragment;") || !code.getTryBlocks().isEmpty())
                throw new IllegalStateException("Unexpected Bluetooth page shortcut");
            switchFromFragment(code,0,1,true);
            return with(m,code);
        }
        boolean gate=(c.equals(MAIN) && n.equals("onCreate")) || (c.equals(COVER) && n.equals("onCreateView"))
                || (c.equals(V1_SETTINGS) && n.equals("initView")) || (c.equals(V2_SETTINGS) && n.equals("onResume"))
                || (c.equals(BT_SWITCH) && n.equals("setToggleVersionOnClicked"));
        boolean home=((c.equals(MAIN)||c.equals(RETAIL)) && n.equals("onCreate"))
                || (settings && n.equals("showVersionTogglePopup")) || (c.equals(V2_SETTINGS) && n.equals("onResume"));
        // Preserve the six overloads that resolve the original localized message.
        // Only the terminal overload sends a service request to PICO VR Display.
        if (m.toString().equals(SW+"utils/Toasts;->show(Ljava/lang/String;ILandroid/graphics/Bitmap;)V")) {
            if (!AccessFlags.STATIC.isSet(m.getAccessFlags())) throw new IllegalStateException("Toasts.show");
            return forward(m,"showSwiftPrompt");
        }
        if (utils && n.equals("handler")) return forward(m,"handler");
        if (c.equals(UTILS) && n.equals("getPowerMode")) return forward(m,"powerMode");
        if (utils && (n.equals("getConfig")||n.equals("setConfig"))) return forward(m,n);
        if (c.equals(UTILS) && n.equals("isAppVisible")) return forward(m,n);
        if (c.equals(SW+"viewmodel/SwiftViewModel;") && n.equals("shouldReloadBluetoothFw")) return forward(m,"needsPicoRadioReload");
        if (c.equals("Lcom/unity3d/player/UnityPlayer;") && n.equals("getUnityNativeLibraryPath")) return forward(m,"unityLibraries");
        if (c.equals(SW+"sdk/SwiftImpl;") && n.equals("isVersionSupported")) return forward(m,"supports");
        if (c.equals(SW+"sdk/SwiftImpl;") && n.equals("getSwiftVersion")) return forward(m,"transport");
        if (c.equals(SW+"feature/Features;") && n.equals("swiftSupport")) return forward(m,"bleAvailable");
        if (n.equals("app") && m.getReturnType().equals(APP) &&
            Set.of(SW+"App;",SW+"utils/Utils;",SW+"sdk/compat/Utils;").contains(c)) return forward(m,"app");
        var code=new MutableMethodImplementation(impl);
        var insns=code.getInstructions();
        boolean changed=false;
        for (int i=insns.size()-1;i>=0;i--) {
            if (!(insns.get(i) instanceof Instruction35c ins) ||
                !(ins.getReference() instanceof MethodReference ref)) continue;
            String owner=ref.getDefiningClass(), method=ref.getName(), result=ref.getReturnType();
            int x=ins.getRegisterC(),y=ins.getRegisterD(),z=ins.getRegisterE();
            if (c.equals(SW+"service/SwiftService;") && owner.equals("Landroid/content/ContentResolver;")
                    && (method.equals("registerContentObserver") || method.equals("unregisterContentObserver"))) {
                boolean register=method.equals("registerContentObserver");
                String observer="Landroid/database/ContentObserver;";
                int read=i-(register?2:1), first=read-(register?5:2);
                if (first<0 || !(insns.get(first) instanceof Instruction35c resolver) ||
                        !resolver.getReference().toString().equals("Landroid/app/Service;->getContentResolver()Landroid/content/ContentResolver;")
                        || !(insns.get(read) instanceof BuilderInstruction22c field)
                        || !field.getReference().toString().equals(c+"->mContentObserver:"+observer)
                        || field.getRegisterA()!=(register?ins.getRegisterF():y)
                        || (register && (!(insns.get(first+2) instanceof Instruction21c key)
                            || !key.getReference().toString().equals("powerlevel")
                            || insns.get(i-1).getOpcode()!=Opcode.CONST_4)))
                    throw new IllegalStateException("Unexpected PICO power observer");
                // Keep the observer field read and the zero also used by setSwiftDiscoverySwitch.
                code.replaceInstruction(i,call(register?"observePower":"releasePower","V",List.of(observer),
                        field.getRegisterA()));
                for (int j=read-1;j>=first;j--) code.removeInstruction(j);
                i-=read-first;
            } else if (gate && (owner.equals(REPO)||owner.equals(ADAPTER)) && method.equals("isVersionSupported")
                    && ins.getRegisterCount()==2 && result.equals("Z")) {
                code.replaceInstruction(i,call("supportsUi","Z",List.of("I"),y));
            } else if ((home || (c.equals(COVER) && n.equals("<init>"))) &&
                    (owner.equals(REPO)||owner.equals(ADAPTER)) && method.equals("getSwiftVersion")
                    && ins.getRegisterCount()==1 && result.equals("I")) {
                code.replaceInstruction(i,call(home?"homeVersion":"coverVersion","I",List.of()));
            } else if (c.equals(COVER) && n.equals("onCreateView$lambda-9") &&
                    ref.toString().equals(STATE+"->setStartCoverUpgrade(Z)V")) {
                code.addInstruction(i+1,call("chooseRetail","V",List.of()));
            } else if (c.equals(SW+"cover/CoverFragment$onCreateView$4$1;") && n.equals("start") &&
                    ref.toString().equals(STATE+"->setStartCover(Z)V")) {
                // Dismiss the upgrade guide as well so the explicit V1 choice cannot loop.
                code.addInstruction(i+1,new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,2,x,y,0,0,0,
                        new ImmutableMethodReference(STATE,"setStartCoverUpgrade",List.of("Z"),"V")));
                code.addInstruction(i+2,call("chooseDeveloper","V",List.of()));
            } else if (utils && n.equals("<clinit>") && owner.equals("Lk8/a;") && method.equals("b")) {
                // Both configuration clients are initialized on first access to Utils.
                // Keep app()/handler() and the independent privacy context cache intact.
                if (ins.getOpcode()!=Opcode.INVOKE_STATIC || !result.equals(owner) ||
                        !(insns.get(i+1) instanceof BuilderInstruction11x move) ||
                        move.getOpcode()!=Opcode.MOVE_RESULT_OBJECT ||
                        !(insns.get(i+2) instanceof BuilderInstruction21c store) ||
                        store.getOpcode()!=Opcode.SPUT_OBJECT || move.getRegisterA()!=store.getRegisterA() ||
                        !store.getReference().toString().equals(c+"->mConfigurationClientService:Lk8/a;"))
                    throw new IllegalStateException("configuration initialization changed");
                for (int j=2;j>=0;j--) code.removeInstruction(i+j);
                configClients++;
            } else if ((c.equals(UTILS)||c.equals(SW+"receiver/SwiftReceiver;")) &&
                    owner.equals(MANAGER) && method.endsWith("bindPersistentService")) {
                // Match the entire factory / result / component / call sequence.
                // Dropping only the final call still initializes PICO's manager.
                if (!(insns.get(i-3) instanceof Instruction35c factory) ||
                        !factory.getReference().toString().equals(MANAGER+"->getInstance()"+MANAGER) ||
                        !(insns.get(i-2) instanceof BuilderInstruction11x move) ||
                        move.getOpcode()!=Opcode.MOVE_RESULT_OBJECT || move.getRegisterA()!=x ||
                        !(insns.get(i-1) instanceof BuilderInstruction21c read) ||
                        read.getOpcode()!=Opcode.SGET_OBJECT || read.getRegisterA()!=y ||
                        !Set.of(UTILS+"->SWIFT_V1_SERVICE:"+COMPONENT,UTILS+"->SWIFT_V2_SERVICE:"+COMPONENT)
                            .contains(read.getReference().toString()) ||
                        !Set.of("bindPersistentService","unbindPersistentService").contains(method))
                    throw new IllegalStateException("service selection changed");
                code.replaceInstruction(i,call(method.startsWith("un")?"unbindLocal":"bindLocal",
                        "V",List.of(COMPONENT),y));
                code.removeInstruction(i-2);
                code.removeInstruction(i-3);
                i-=2;
                managerLookups++;
            } else if ((c.equals(SW+"SwiftActivity;") || c.equals(SW+"profile/SwiftV2Event$Companion;")) &&
                    method.equals("startService") && result.equals(COMPONENT) && ins.getRegisterCount()==2) {
                code.replaceInstruction(i,call("startSwiftService",COMPONENT,
                        List.of("Landroid/content/Context;","Landroid/content/Intent;"),x,y));
            } else if (c.equals(SW+"SwiftApplication;") && n.equals("onCreate") &&
                    owner.equals(APP) && method.equals("onCreate")) {
                code.addInstruction(i+1,call("init","V",List.of(APP),x));
            } else if (c.startsWith(SW) && method.equals("sendBroadcast") && ins.getRegisterCount()==2 &&
                      owner.startsWith("Landroid/") && ref.getParameterTypes().get(0).toString().equals("Landroid/content/Intent;")) {
                code.replaceInstruction(i,call("send",result,List.of("Landroid/content/Context;","Landroid/content/Intent;"),x,y));
            } else if (owner.equals("Landroid/os/ServiceManager;") && method.equals("getService")) {
                code.replaceInstruction(i,call("service",result,List.of(STR),x));
            } else if (owner.equals("Landroid/os/Build;") && method.equals("getSerial")) {
                code.replaceInstruction(i,call("noHardwareSerial",STR,List.of()));
            } else if (owner.equals(BT) && method.equals("getProfileConnectionState")) {
                code.replaceInstruction(i,call("profile",result,List.of(BT,"I"),x,y));
            } else if (owner.equals(BT) && method.equals("isEnabled")) {
                code.replaceInstruction(i,call("bluetoothEnabled",result,List.of(BT),x));
            } else if (owner.equals(BT) && method.equals("enable")) {
                code.replaceInstruction(i,call("requestBluetooth",result,List.of(BT),x));
            } else if (c.startsWith(SW) && method.equals("registerReceiver") && ins.getRegisterCount()==3 &&
                    result.equals("Landroid/content/Intent;") && owner.startsWith("Landroid/")) {
                code.replaceInstruction(i,call("register",result,List.of("Landroid/content/Context;",
                    "Landroid/content/BroadcastReceiver;","Landroid/content/IntentFilter;"),x,y,z));
            } else continue;
            changed=true;
        }
        return changed?with(m,code):m;
    }
    static ClassDef adapt(ClassDef cls) {
        String name=cls.getType();
        if (!name.startsWith(SW) && !Set.of(PERIPHERAL,"Lc2/d;","Ln5/a;","Lt/b;",
                "Lcom/unity3d/player/i;","Lcom/unity3d/player/j;","Lcom/unity3d/player/UnityPlayer;","Lm8/a;","Lq2/q0$b;","Lcom/pvr/common/CommonUtils;").contains(name)) return cls;
        List<Method> methods=new ArrayList<>();
        for (Method m:cls.getMethods()) methods.add(adapt(m));
        PatchSwiftFit.addConstructor(name,methods);
        PatchSwiftRestore.addMethods(name,methods);
        PatchSwiftDkCalibration.addMethods(name,methods);
        return new ImmutableClassDef(name,cls.getAccessFlags(),cls.getSuperclass(),cls.getInterfaces(),
            cls.getSourceFile(),cls.getAnnotations(),cls.getFields(),methods);
    }
    static Set<String> classes(DexFile d) {
        Set<String> names=new TreeSet<>();
        for (var c:d.getClasses()) names.add(c.getType());
        return names;
    }
    public static void main(String[] args) throws Exception {
        Opcodes ops=Opcodes.forApi(29);
        var input=DexFileFactory.loadDexFile(new File(args[0]),ops);
        var pool=new DexPool(ops);
        for (var c:input.getClasses()) pool.internClass(adapt(c));
        PatchSwiftFit.check();
        PatchSwiftAvatar.check();
        PatchSwiftRestore.check();
        PatchSwiftCalibration.check();
        PatchSwiftDkCalibration.check();
        var store=new FileDataStore(new File(args[1]));
        try {pool.writeTo(store);} finally {store.close();}
        var output=DexFileFactory.loadDexFile(new File(args[1]),ops);
        var helper=DexFileFactory.loadDexFile(new File(args[2]),ops);
        if (!classes(input).equals(classes(output)) || output.getClasses().size()!=5670
            || !Collections.disjoint(classes(output),classes(helper))) throw new IllegalStateException("classes");
        Set<String> methods=new HashSet<>();
        for(var c:helper.getClasses()) for(var m:c.getMethods())
            if (AccessFlags.PUBLIC.isSet(m.getAccessFlags()) && AccessFlags.STATIC.isSet(m.getAccessFlags()))
                methods.add(m.toString());
        Set<String> cached=new HashSet<>();
        for (var c:output.getClasses()) for (var m:c.getMethods()) {
            if (!m.getName().equals("app") || !m.getReturnType().equals(APP) || m.getImplementation()==null) continue;
            var instructions=new ArrayList<org.jf.dexlib2.iface.instruction.Instruction>();
            m.getImplementation().getInstructions().forEach(instructions::add);
            if (instructions.size()==4 && instructions.get(0) instanceof Instruction35c call &&
                    call.getReference().toString().equals(BRIDGE+"->app()"+APP) &&
                    instructions.get(1).getOpcode()==Opcode.MOVE_RESULT_OBJECT &&
                    instructions.get(2) instanceof Instruction21c write && write.getOpcode()==Opcode.SPUT_OBJECT &&
                    write.getRegisterA()==0 && write.getReference().toString().equals(c.getType()+"->app:"+APP) &&
                    instructions.get(3).getOpcode()==Opcode.RETURN_OBJECT)
                cached.add(c.getType());
        }
        if (!cached.equals(Set.of(SW+"App;",SW+"utils/Utils;",SW+"sdk/compat/Utils;")))
            throw new IllegalStateException("Application lookup must populate Swift's cached context: "+cached);
        System.out.println("Verified 3 Application cache writes for the privacy, cover and SDK paths");
        Map<String,Integer> seen=new TreeMap<>();
        for(var c:output.getClasses()) for(var m:c.getMethods()) if(m.getImplementation()!=null)
            for(var i:m.getImplementation().getInstructions()) {
                if (!(i instanceof Instruction35c ins) || !(ins.getReference() instanceof MethodReference ref) ||
                    !ref.getDefiningClass().equals(BRIDGE)) continue;
                if (!methods.contains(ref.toString())) throw new IllegalStateException(ref.toString());
                seen.merge(ref.getName(),1,Integer::sum);
            }
        System.out.println("Swift 5670 original classes, platform calls: "+seen);
        if (seen.get("send")!=21) throw new IllegalStateException("broadcast count");
        if (!edits.equals(seen) || seen.getOrDefault("bindDkImage",0)!=1 ||
            seen.get("service")!=2 || seen.get("app")!=3 || seen.get("init")!=1 ||
            configClients!=2 || managerLookups!=13 || seen.get("getConfig")!=2 || seen.get("setConfig")!=2 ||
            seen.get("bindLocal")!=7 || seen.get("unbindLocal")!=6 || seen.get("startSwiftService")!=2 ||
            seen.getOrDefault("showSwiftPrompt",0)!=1 || seen.getOrDefault("previewResumed",0)!=2 ||
            seen.getOrDefault("previewPaused",0)!=5 || seen.getOrDefault("adjustFloor",0)!=1 ||
            seen.getOrDefault("resetPreviewTips",0)!=2 || seen.getOrDefault("previewTips",0)!=2 ||
            seen.getOrDefault("previewDifference",0)!=2 || seen.getOrDefault("finishDkCalibration",0)!=1 ||
            seen.getOrDefault("handler",0)!=2 || seen.getOrDefault("powerMode",0)!=1 ||
            seen.getOrDefault("observePower",0)!=1 || seen.getOrDefault("releasePower",0)!=1 ||
            seen.getOrDefault("offerStorageRequest",0)!=1 || seen.getOrDefault("uiCalibration",0)!=6 ||
            seen.getOrDefault("fitnessHeight",0)!=4 || seen.getOrDefault("hasHeightUi",0)!=1 ||
            seen.getOrDefault("confirmHeight",0)!=1 || seen.getOrDefault("heightChoice",0)!=1 ||
            seen.getOrDefault("puiVersion",0)!=2 || seen.getOrDefault("internalVersion",0)!=1 ||
            seen.getOrDefault("supportsUi",0)!=9 || seen.getOrDefault("homeVersion",0)!=5 ||
            seen.getOrDefault("coverVersion",0)!=1 || seen.getOrDefault("switchUi",0)!=3 ||
            seen.getOrDefault("chooseRetail",0)!=1 || seen.getOrDefault("chooseDeveloper",0)!=1 ||
            seen.get("isAppVisible")!=1 || seen.get("transport")!=1 || seen.get("supports")!=1 ||
            seen.get("bleAvailable")!=1 || seen.get("profile")!=4 || seen.get("noHardwareSerial")!=2 ||
            seen.get("bluetoothEnabled")!=6 || seen.get("requestBluetooth")!=1 || seen.get("register")!=19 || seen.get("needsPicoRadioReload")!=1 || seen.get("unityLibraries")!=1) throw new IllegalStateException("patch count");
    }
}
