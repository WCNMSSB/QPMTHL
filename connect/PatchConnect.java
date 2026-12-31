import java.io.File;
import java.util.*;
import org.jf.dexlib2.*;
import org.jf.dexlib2.builder.MutableMethodImplementation;
import org.jf.dexlib2.builder.instruction.*;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.formats.Instruction11x;
import org.jf.dexlib2.immutable.reference.ImmutableFieldReference;
import org.jf.dexlib2.iface.instruction.formats.Instruction21c;
import org.jf.dexlib2.iface.instruction.formats.Instruction35c;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.StringReference;
import org.jf.dexlib2.immutable.*;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.writer.io.FileDataStore;
import org.jf.dexlib2.writer.pool.DexPool;

/** Call site adaptations for the verified Connect 10.6.6 dex only. Run on JDK 17. */
public final class PatchConnect {
    static final String HELPER = "Ldev/qph/connect/QuestCompat;";
    static final String CONTEXT = "Landroid/content/Context;";
    static final String SERVICE = "Landroid/app/Service;";
    static final String STRING = "Ljava/lang/String;";
    static final String DEVICE = "Lcom/picovr/picostreamassistant/util/DeviceUtil;";
    static final String DS = "Lcom/picoxr/streaming/deviceservice/";
    static final String NATIVE_EVENTS = DS + "DeviceServiceNativeEventHandler;";
    static final String SERVER = DS + "StreamingDeviceService;";
    static final String TIPS = DS + "ui/activity/SwiftCalibratingTipsActivity;";
    static final String UTIL = DS + "util/AppUtil;";
    static final String SWIFT_PACKAGE = "com.pvr.swift";
    static final String API = "Lcom/picoxr/streaming/picoconnecthmd/PssAPi;";
    static final String POWER = "Lw2/k;";
    static final String PROMPT = "Ldev/qph/connect/PromptWindow;";
    static final Set<String> PROMPTS = Set.of(
            "Lcom/picovr/picostreamassistant/ui/ControllerRemindActivity;", TIPS,
            DS + "ui/activity/StreamAuthorityActivity;");
    static int usbGuards, wifiBeans, powerReports;
    static final Set<String> LOCAL = Set.of(
            DS + "receiver/StreamEventReceiver;",
            "Lcom/picovr/picostreamassistant/receiver/BroadcastEventReceiver;",
            "Lcom/bytedance/pico/platform/sdk/core/UserCenterBroadcastReceiver;",
            "Lcom/bytedance/pico/platform/sdk/ones/old/OldAccountManager;",
            "Lu1/a;", "Lu1/f;", "Lx0/e;");
    static final Set<String> APP = Set.of(DEVICE, UTIL, SERVER, TIPS, NATIVE_EVENTS, "Lm2/f;", "Lj2/b;", "Ls2/a;",
            DS + "StreamingGameActivity;",
            "Lcom/bytedance/connectivity/wifi/WifiAdapter$a;", "Lcom/pxr/net/NetworkPxrAdapter$1;",
            "Lcom/pxr/net/common/wifi/ChannelsEnvironment;", "Lcom/pxr/net/common/wifi/ScanResultBean;",
            "Ld/a;", "Ld/b;", "Ld/c;", POWER);
    static final Map<String, Integer> EXPECT = Map.ofEntries(
            Map.entry("noPicoSerial", 2), Map.entry("installationId", 1), Map.entry("deviceProperty", 3),
            Map.entry("streamProduct", 1),
            Map.entry("registerLocal", 10), Map.entry("steamRequestResult", 1), Map.entry("startGame", 1),
            Map.entry("launchSwift", 1), Map.entry("openSwift", 1), Map.entry("getScanResults", 6),
            Map.entry("startScan", 3), Map.entry("swiftRequest", 1), Map.entry("swiftPackage", 1),
            Map.entry("swiftPrompt", 1), Map.entry("swiftCancelled", 1), Map.entry("watchVr", 1));

    static BuilderInstruction35c marker(String name) {
        return new BuilderInstruction35c(Opcode.INVOKE_STATIC, 0, 0, 0, 0, 0, 0,
                new ImmutableMethodReference(HELPER, name, List.of(), "V"));
    }

    static BuilderInstruction35c call(Instruction35c src, String name, List<String> args, String result) {
        if (args.size() != src.getRegisterCount()) throw new IllegalArgumentException(name);
        return new BuilderInstruction35c(Opcode.INVOKE_STATIC, src.getRegisterCount(),
                src.getRegisterC(), src.getRegisterD(), src.getRegisterE(), src.getRegisterF(),
                src.getRegisterG(), new ImmutableMethodReference(HELPER, name, args, result));
    }

    static BuilderInstruction35c oneArg(String name, int reg, String type, String result) {
        return new BuilderInstruction35c(Opcode.INVOKE_STATIC, 1, reg, 0, 0, 0, 0,
                new ImmutableMethodReference(HELPER, name, List.of(type), result));
    }

    // Keep the original public WifiInfo reads and channel calculation. PICO firmware's
    // hidden generation method and txBadRate field do not exist on this Quest build.
    static Method wifiInfo(Method method, MethodImplementation original) {
        if (original.getRegisterCount()!=7 || !method.getReturnType().equals("Ld/c;"))
            throw new IllegalStateException("Unexpected Wi-Fi info reader");
        List<Instruction> kept=new ArrayList<>();
        boolean reached=false, seenRate=false;
        for (var insn:original.getInstructions()) {
            if (insn instanceof Instruction21c constant && constant.getReference() instanceof StringReference text) {
                if (text.getString().equals("getWifiGeneration")) reached=true;
                if (text.getString().equals("txBadRate")) seenRate=true;
            }
            if (!reached) kept.add(insn);
        }
        if (!reached || !seenRate || kept.get(kept.size()-1).getOpcode()!=Opcode.IPUT)
            throw new IllegalStateException("Unexpected Wi-Fi fields");
        // The pinned method keeps WifiInfo in v0, this in v6. No original prefix branch
        // targets a removed instruction, and the old try/catch covers only reflection.
        var code=new MutableMethodImplementation(new ImmutableMethodImplementation(7,kept,List.of(),List.of()));
        code.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL,1,0,0,0,0,0,
            new ImmutableMethodReference("Landroid/net/wifi/WifiInfo;","getWifiStandard",List.of(),"I")));
        code.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT,1));
        code.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC,1,1,0,0,0,0,
            new ImmutableMethodReference("Ljava/lang/Integer;","valueOf",List.of("I"),"Ljava/lang/Integer;")));
        code.addInstruction(new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT,1));
        code.addInstruction(new BuilderInstruction22c(Opcode.IPUT_OBJECT,1,6,
            new ImmutableFieldReference("Ld/c;","g","Ljava/lang/Integer;")));
        // The rate is used only for logging and change detection. Negative denotes unavailable.
        code.addInstruction(new BuilderInstruction21lh(Opcode.CONST_WIDE_HIGH16,0,Double.doubleToRawLongBits(-1.0)));
        code.addInstruction(new BuilderInstruction22c(Opcode.IPUT_WIDE,0,6,new ImmutableFieldReference("Ld/c;","i","D")));
        code.addInstruction(new BuilderInstruction11x(Opcode.RETURN_OBJECT,6));
        wifiBeans++;
        return new ImmutableMethod(method.getDefiningClass(),method.getName(),method.getParameters(),method.getReturnType(),
            method.getAccessFlags(),method.getAnnotations(),method.getHiddenApiRestrictions(),code);
    }

    static Method adapt(Method method) {
        var code = method.getImplementation();
        if (code == null) return method;
        String owner = method.getDefiningClass(), name = method.getName();
        if (owner.equals(POWER) && name.equals("d")) {
            // Quest lacks both poweradvisor and its framework interface. The original
            // helper returns void on a missing service, but first resolves its Stub.
            if (!AccessFlags.STATIC.isSet(method.getAccessFlags()) ||
                    !method.toString().equals(POWER+"->d("+STRING+STRING+"I"+STRING+")V"))
                throw new IllegalStateException("Unexpected power scene reporter");
            int calls=0;
            for (var insn : code.getInstructions())
                if (insn instanceof Instruction35c call && call.getReference() instanceof MethodReference ref
                        && ref.getDefiningClass().equals("Landroid/os/IPowerAdvisor$Stub;")
                        && ref.getName().equals("asInterface")) calls++;
            if (calls!=1) throw new IllegalStateException("Missing PICO power scene lookup");
            var unsupported=new MutableMethodImplementation(4);
            unsupported.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
            powerReports++;
            return new ImmutableMethod(owner,name,method.getParameters(),method.getReturnType(),
                    method.getAccessFlags(),method.getAnnotations(),method.getHiddenApiRestrictions(),unsupported);
        }
        if (owner.equals("Ld/c;") && name.equals("a")) return wifiInfo(method,code);
        if (owner.equals(SERVER) && name.equals("startSwiftApp")) {
            // Replace only the PICO global VST delivery with the explicit local
            // app entry. The caller still decides between direct launch and tips.
            if (!AccessFlags.STATIC.isSet(method.getAccessFlags()) || !method.getReturnType().equals("V")
                    || !method.toString().endsWith("startSwiftApp(" + CONTEXT + STRING + "I)V"))
                throw new IllegalStateException("Unexpected Swift entry point");
            var prompt = new MutableMethodImplementation(3);
            prompt.addInstruction(new BuilderInstruction35c(Opcode.INVOKE_STATIC, 3, 0, 1, 2, 0, 0,
                    new ImmutableMethodReference(HELPER, "launchSwift", List.of(CONTEXT, STRING, "I"), "V")));
            prompt.addInstruction(new BuilderInstruction10x(Opcode.RETURN_VOID));
            return new ImmutableMethod(owner, name, method.getParameters(), method.getReturnType(),
                    method.getAccessFlags(), method.getAnnotations(), method.getHiddenApiRestrictions(), prompt);
        }
        var mutable = new MutableMethodImplementation(code);
        var insns = mutable.getInstructions();
        boolean changed = false;
        for (int i = insns.size() - 1; i >= 0; i--) {
            if (!(insns.get(i) instanceof Instruction35c src)
                    || !(src.getReference() instanceof MethodReference ref)) continue;
            String callee = ref.getDefiningClass(), target = ref.getName();
            List<String> args = new ArrayList<>();
            ref.getParameterTypes().forEach(t -> args.add(t.toString()));
            String result = ref.getReturnType();
            if (PROMPTS.contains(owner) && name.equals("onCreate") && target.equals("setContentView")) {
                if (!args.equals(List.of("I")) || src.getRegisterCount()!=2)
                    throw new IllegalStateException("Unexpected prompt layout setup");
                mutable.addInstruction(i+1, new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                        1, src.getRegisterC(), 0, 0, 0, 0,
                        new ImmutableMethodReference(PROMPT, "fitPrompt", List.of("Landroid/app/Activity;"), "V")));
            } else if (owner.equals(DS+"StreamingGameActivity;") && name.equals("onCreate")
                    && callee.equals(owner) && target.equals("updateGameContext")) {
                if (!args.equals(List.of(CONTEXT)) || src.getRegisterCount()!=2 ||
                        src.getRegisterC()!=src.getRegisterD() || insns.get(i+1).getOpcode()!=Opcode.RETURN_VOID)
                    throw new IllegalStateException("Unexpected VR context setup");
                mutable.addInstruction(i+1,oneArg("watchVr",src.getRegisterC(),"Landroid/app/Activity;","V"));
            } else if (owner.equals(NATIVE_EVENTS) && name.equals("initUsbState") &&
                    callee.equals(CONTEXT) && target.equals("registerReceiver")) {
                // No sticky USB_STATE broadcast yet. Leave the initial connection state untouched.
                if (!(insns.get(i+1) instanceof org.jf.dexlib2.iface.instruction.formats.Instruction11x value)
                        || value.getOpcode()!=Opcode.MOVE_RESULT_OBJECT ||
                        insns.get(insns.size()-1).getOpcode()!=Opcode.RETURN_VOID)
                    throw new IllegalStateException("Unexpected initial USB state handling");
                var exit=mutable.newLabelForIndex(insns.size()-1);
                mutable.addInstruction(i+2, new BuilderInstruction21t(Opcode.IF_EQZ,value.getRegisterA(),exit));
                usbGuards++;
            } else if (callee.equals("Landroid/net/wifi/WifiManager;")
                    && (target.equals("getScanResults") || target.equals("startScan"))) {
                mutable.replaceInstruction(i, call(src, target, List.of(callee), result));
            } else if ("Landroid/os/Build;".equals(callee) && target.equals("getSerial")) {
                if (owner.equals("Lm2/f;") && name.equals("t")) {
                    // The original move-result-object v1 after getSerial stays in place.
                    mutable.replaceInstruction(i, new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                            0, 0, 0, 0, 0, 0, new ImmutableMethodReference(DS + "PicoServiceApplication;",
                                    "getAppContext", List.of(), CONTEXT)));
                    mutable.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 1));
                    mutable.addInstruction(i + 2, oneArg("installationId", 1, CONTEXT, STRING));
                } else if ((owner.equals(DEVICE) && name.equals("c"))
                        || (owner.equals(UTIL) && name.equals("supportAutoConnect"))) {
                    mutable.replaceInstruction(i, call(src, "noPicoSerial", args, result));
                } else throw new IllegalStateException("Unexpected serial use");
            } else if (callee.equals(UTIL) && target.equals("getSystemProperties")
                    && ((owner.equals("Lm2/f;") && name.equals("t"))
                    || (owner.equals("Lj2/b;") && name.equals("b"))
                    || (owner.equals(UTIL) && name.equals("getProductName")))) {
                mutable.replaceInstruction(i, call(src, owner.equals(UTIL) ? "streamProduct" : "deviceProperty",
                                                  args, result));
            } else if (LOCAL.contains(owner) && (callee.equals(CONTEXT) || callee.equals(SERVICE))
                    && target.equals("registerReceiver")) {
                args.add(0, CONTEXT);
                mutable.replaceInstruction(i, call(src, "registerLocal", args, result));
            } else if (owner.equals(SERVER) && name.equals("startNativeGameActivity")
                    && callee.equals(SERVICE) && target.equals("startActivity")) {
                args.add(0, SERVICE);
                mutable.replaceInstruction(i, call(src, "startGame", args, result));
            } else if (owner.equals(TIPS) && name.equals("jumpToSwiftApp")
                    && callee.equals(SERVER) && target.equals("jumpToSwiftApp")) {
                mutable.replaceInstruction(i, call(src, "openSwift", args, result));
            } else if (owner.equals(SERVER) && name.equals("startBodyCalibrateApp")
                    && callee.equals(UTIL) && target.equals("isPackageExist")) {
                if (!result.equals("Z") ||
                        !(insns.get(i+1) instanceof org.jf.dexlib2.iface.instruction.formats.Instruction11x value)
                        || value.getOpcode() != Opcode.MOVE_RESULT)
                    throw new IllegalStateException("Unexpected Swift package check");
                mutable.addInstruction(i + 2, oneArg("swiftPackage", value.getRegisterA(), "Z", "V"));
            } else if (owner.equals(TIPS) && name.equals("onResume") && target.equals("onResume")
                    && src.getOpcode() == Opcode.INVOKE_SUPER) {
                mutable.addInstruction(i + 1, marker("swiftPrompt"));
            } else if (owner.equals(TIPS) && name.equals("lambda$onCreate$1") && target.equals("finish")) {
                mutable.addInstruction(i, marker("swiftCancelled"));
            } else if (owner.equals("Ls2/a;") && name.equals("o")
                    && callee.equals(API) && target.equals("startSteamVR")) {
                if (!result.equals("I") || insns.get(i + 1).getOpcode() != Opcode.RETURN_VOID)
                    throw new IllegalStateException("Expected an unused SteamVR result");
                mutable.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                mutable.addInstruction(i + 2, oneArg("steamRequestResult", 0, "I", "V"));
            } else continue;
            changed = true;
        }
        if (owner.equals(NATIVE_EVENTS) && name.equals("handleStartSwiftApp")
                && method.toString().endsWith("handleStartSwiftApp(II)V")) {
            mutable.addInstruction(0, marker("swiftRequest"));
            changed = true;
        }
        if (!changed) return method;
        return new ImmutableMethod(owner, name, method.getParameters(), method.getReturnType(),
                method.getAccessFlags(), method.getAnnotations(), method.getHiddenApiRestrictions(), mutable);
    }

    static ClassDef adapt(ClassDef cls) {
        if (!APP.contains(cls.getType()) && !LOCAL.contains(cls.getType()) && !PROMPTS.contains(cls.getType())) return cls;
        List<Method> methods = new ArrayList<>();
        for (var method : cls.getMethods()) methods.add(adapt(method));
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(), cls.getSuperclass(),
                cls.getInterfaces(), cls.getSourceFile(), cls.getAnnotations(), cls.getFields(), methods);
    }

    // Inspect the serialized DEX. A retained method name or event string alone
    // cannot establish that the request is sent and its result returned.
    static void displayCall(Map<String, Method> methods, String caller, String target,
                            Opcode opcode, String event) {
        Method from = methods.get(caller), to = methods.get(target);
        if (from == null || from.getImplementation() == null || to == null
                || AccessFlags.STATIC.isSet(to.getAccessFlags()) != (opcode == Opcode.INVOKE_STATIC)
                || (event != null && !AccessFlags.NATIVE.isSet(to.getAccessFlags())))
            throw new IllegalStateException("Invalid desktop method: " + caller + " -> " + target);
        List<Instruction> code = new ArrayList<>();
        from.getImplementation().getInstructions().forEach(code::add);
        int calls = 0;
        for (int i = 0; i < code.size(); i++) {
            if (!(code.get(i) instanceof Instruction35c call) || !to.equals(call.getReference())) continue;
            if (call.getOpcode() != opcode || i + 2 >= code.size()
                    || !(code.get(i+1) instanceof Instruction11x result) || result.getOpcode() != Opcode.MOVE_RESULT
                    || !(code.get(i+2) instanceof Instruction11x ret) || ret.getOpcode() != Opcode.RETURN
                    || result.getRegisterA() != ret.getRegisterA())
                throw new IllegalStateException("Unexpected desktop result handling in " + caller);
            if (event != null && (i == 0 || !(code.get(i-1) instanceof Instruction21c constant)
                    || constant.getOpcode() != Opcode.CONST_STRING || constant.getRegisterA() != call.getRegisterC()
                    || !event.equals(((StringReference) constant.getReference()).getString())))
                throw new IllegalStateException("Unexpected desktop event in " + caller);
            calls++;
        }
        if (calls != 1) throw new IllegalStateException("Expected one " + target + " call in " + caller);
    }

    static void verifyDesktop(DexBackedDexFile out) {
        String display = "Lcom/picovr/picostreamassistant/display/";
        String manager = display + "a;";
        String hmd = "Lcom/picoxr/streaming/picoconnecthmd/";
        String base = hmd + "BaseHandler;", handler = hmd + "PssConnectHandler;";
        String request = hmd + "bean/event/request/";
        String start = "->startDisplay(" + request + "DisplayStreamingRequest;)I";
        String stop = "->stopDisplay(" + request + "StopDisplayStreamingRequest;)I";
        var owners = Set.of(manager, API, base, handler, POWER);
        Map<String, Method> methods = new HashMap<>();
        for (var cls : out.getClasses())
            if (owners.contains(cls.getType()))
                for (var method : cls.getMethods()) methods.put(method.toString(), method);

        displayCall(methods, manager + "->I1(Ljava/util/List;)I", API + start, Opcode.INVOKE_STATIC, null);
        displayCall(methods, manager + "->Z(Z" + display + "PssDisplay;)I", API + stop, Opcode.INVOKE_STATIC, null);
        for (String signature : List.of(start, stop))
            displayCall(methods, API + signature, base + signature, Opcode.INVOKE_VIRTUAL, null);
        displayCall(methods, handler + start, handler + "->nativeStartDisplay(" + STRING + STRING + "Ljava/util/List;)I",
                Opcode.INVOKE_STATIC, "StartDisplayStreamingRequest");
        // The original stop path sends JSON. There is no nativeStopDisplay entry.
        displayCall(methods, handler + stop, handler + "->nativeSendJsonEvent(" + STRING + STRING + ")I",
                Opcode.INVOKE_STATIC, "StopDisplayStreamingRequest");

        Method power = methods.get(POWER + "->d(" + STRING + STRING + "I" + STRING + ")V");
        if (power == null || !AccessFlags.STATIC.isSet(power.getAccessFlags()) || power.getImplementation() == null)
            throw new IllegalStateException("Missing power scene reporter");
        var body = power.getImplementation().getInstructions().iterator();
        if (!body.hasNext() || body.next().getOpcode() != Opcode.RETURN_VOID || body.hasNext())
            throw new IllegalStateException("Expected only return-void in power scene reporter");
        System.out.println("Verified desktop start/stop calls, native events, return codes and power reporter");
    }

    static void verify(DexBackedDexFile out, DexBackedDexFile helper, int classes) {
        if (out.getClasses().size() != classes) throw new IllegalStateException("Class count changed");
        verifyDesktop(out);
        for (var dex : List.of(out, helper)) {
            Set<String> strings = new HashSet<>();
            for (var text : dex.getStringReferences()) strings.add(text.getString());
            if (strings.stream().anyMatch(s -> s.startsWith("Landroid/os/IPowerAdvisor")
                    || s.equals("poweradvisor") || s.equals("notePowerSceneState")))
                throw new IllegalStateException("Unresolved PICO PowerAdvisor dependency");
            if (strings.contains("pvr.intent.action.swift.vst")
                    || !strings.contains(SWIFT_PACKAGE)
                    || (dex == helper && !strings.contains("com.pvr.swift.MainActivity")))
                throw new IllegalStateException("Unexpected Swift component or broadcast");
        }
        Set<String> methods = new HashSet<>();
        for (var cls : helper.getClasses())
            for (var method : cls.getMethods())
                if (AccessFlags.PUBLIC.isSet(method.getAccessFlags()) && AccessFlags.STATIC.isSet(method.getAccessFlags()))
                    methods.add(method.toString());
        Map<String, Integer> seen = new TreeMap<>();
        Map<String, Integer> properties = new TreeMap<>();
        Map<String, Integer> prompts = new TreeMap<>();
        int steam = 0;
        for (var cls : out.getClasses()) {
            if (!APP.contains(cls.getType()) && !LOCAL.contains(cls.getType()) && !PROMPTS.contains(cls.getType())) continue;
            for (var method : cls.getMethods()) {
                if (method.getImplementation() == null) continue;
                for (var insn : method.getImplementation().getInstructions()) {
                    if (!(insn instanceof Instruction35c i) || !(i.getReference() instanceof MethodReference m)) continue;
                    String owner = m.getDefiningClass(), name = m.getName();
                    if (owner.equals(PROMPT)) {
                        if (!PROMPTS.contains(cls.getType()) || !method.getName().equals("onCreate")
                                || !name.equals("fitPrompt") || !methods.contains(m.toString()))
                            throw new IllegalStateException("Unexpected prompt adapter: " + method + " -> " + m);
                        prompts.merge(cls.getType(), 1, Integer::sum);
                    }
                    if (owner.equals("Landroid/os/Build;") && name.equals("getSerial"))
                        throw new IllegalStateException("Unexpected serial call");
                    if (owner.equals(API) && name.equals("startSteamVR")) steam++;
                    if (!owner.equals(HELPER)) continue;
                    if (!methods.contains(m.toString())) throw new IllegalStateException("Unresolved " + m);
                    if (name.equals("deviceProperty") || name.equals("streamProduct"))
                        properties.merge(method + " " + name, 1, Integer::sum);
                    seen.merge(name, 1, Integer::sum);
                }
            }
        }
        if (!properties.equals(Map.of(
                UTIL + "->getProductName()" + STRING + " streamProduct", 1,
                "Lm2/f;->t()V deviceProperty", 2,
                "Lj2/b;->b()Lcom/picoxr/streaming/picoconnecthmd/bean/content/PICOConnectAppInfo; deviceProperty", 1)))
            throw new IllegalStateException("Unexpected product/name call sites " + properties);
        if (!prompts.keySet().equals(PROMPTS) || prompts.values().stream().anyMatch(n -> n != 1))
            throw new IllegalStateException("Unexpected prompt adapters " + prompts);
        if (!seen.equals(EXPECT) || steam != 1 || usbGuards != 1 || wifiBeans != 1 || powerReports != 1)
            throw new IllegalStateException("Unexpected counts " + seen);
        System.out.println("Verified one optional PICO power report removed, no PowerAdvisor references");
        System.out.println("Connect " + classes + " classes, one original SteamVR request site, " + seen);
    }

    public static void main(String[] args) throws Exception {
        Opcodes ops = Opcodes.forApi(29);
        var input = DexFileFactory.loadDexFile(new File(args[0]), ops);
        var pool = new DexPool(ops);
        for (var cls : input.getClasses()) pool.internClass(adapt(cls));
        var store = new FileDataStore(new File(args[1]));
        try { pool.writeTo(store); } finally { store.close(); }
        verify(DexFileFactory.loadDexFile(new File(args[1]), ops),
                DexFileFactory.loadDexFile(new File(args[2]), ops), input.getClasses().size());
    }
}
