import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.instruction.*;

/** Use bytecode from the signed APK, including the D8-compiled compatibility class. */
public final class ConnectProductTest {
    static final String COMPAT = "Ldev/qph/connect/QuestCompat;->";
    static final String INFO = "Lcom/picoxr/streaming/picoconnecthmd/bean/content/DeviceInfo;->";
    static final String KEY = "pxr.vendorhw.product.model";

    static List<String> references(DexBackedDexFile dex, String owner, String name) {
        List<String> refs = new ArrayList<>();
        int found = 0;
        for (var cls : dex.getClasses()) if (owner.equals(cls.getType())) {
            for (var method : cls.getMethods()) if (method.getName().equals(name)) {
                ++found;
                for (var ins : method.getImplementation().getInstructions())
                    if (ins instanceof ReferenceInstruction r) refs.add(r.getReference().toString());
            }
        }
        assert found == 1 : owner + name;
        return refs;
    }
    static void ordered(List<String> refs, String... items) {
        int index = 0;
        for (var ref : refs)
            if (ref.startsWith(items[index]) && ++index == items.length) return;
        throw new AssertionError("Missing " + items[index] + " in " + refs);
    }
    static DexBackedDexFile load(ZipFile apk, String name) throws IOException {
        try (var stream = new BufferedInputStream(apk.getInputStream(apk.getEntry(name)))) {
            return DexBackedDexFile.fromInputStream(Opcodes.forApi(29), stream);
        }
    }
    static List<String> flow(DexBackedDexFile dex,String owner,String name) {
        for (var cls : dex.getClasses()) if (owner.equals(cls.getType()))
            for (var method : cls.getMethods()) if (name.equals(method.getName())) {
                List<Instruction> instructions = new ArrayList<>();
                List<Integer> addresses = new ArrayList<>();
                Map<Integer,Integer> indices = new HashMap<>();
                int address = 0;
                for (var ins : method.getImplementation().getInstructions()) {
                    indices.put(address,instructions.size());
                    if (!(ins instanceof ReferenceInstruction r && r.getReference().toString()
                            .startsWith(COMPAT+"swiftPackage("))) {
                        instructions.add(ins);
                        addresses.add(address);
                    }
                    address += ins.getCodeUnits();
                }
                List<String> result = new ArrayList<>();
                for (int i = 0; i < instructions.size(); ++i) {
                    var ins = instructions.get(i);
                    String row = ins.getOpcode().toString();
                    if (ins instanceof FiveRegisterInstruction r)
                        row += ":"+r.getRegisterCount()+","+r.getRegisterC()+","+r.getRegisterD()
                            +","+r.getRegisterE()+","+r.getRegisterF()+","+r.getRegisterG();
                    else if (ins instanceof TwoRegisterInstruction r)
                        row += ":"+r.getRegisterA()+","+r.getRegisterB();
                    else if (ins instanceof OneRegisterInstruction r) row += ":"+r.getRegisterA();
                    if (ins instanceof WideLiteralInstruction r) row += " literal="+r.getWideLiteral();
                    if (ins instanceof ReferenceInstruction r) row += " ref="+r.getReference();
                    if (ins instanceof OffsetInstruction r) row += " target="+indices.get(addresses.get(i)+r.getCodeOffset());
                    result.add(row);
                }
                return result;
            }
        throw new AssertionError(owner+name);
    }
    static void calibration(DexBackedDexFile main, DexBackedDexFile helper, String stockPath) {
        String ds = "Lcom/picoxr/streaming/deviceservice/";
        String server = ds + "StreamingDeviceService;";
        String handler = ds + "DeviceServiceNativeEventHandler;";
        String ui = ds + "ui/activity/SwiftCalibratingTipsActivity;";
        String util = ds + "util/AppUtil;";
        String target = "com.pvr.swift";
        String intent = "Landroid/content/Intent;->";
        String compat = "Ldev/qph/connect/QuestCompat;";
        String game = ds + "StreamingGameActivity;";
        ordered(references(main, game, "onCreate"), game+"->checkPssStateValid(",
                game+"->updateGameContext(", COMPAT+"watchVr(Landroid/app/Activity;)V");
        ordered(references(helper, compat, "watchVr"), "Ldev/qph/connect/DkSession;->install(");
        for (var dex : List.of(main, helper)) {
            for (var item : dex.getStringReferences()) {
                String value = item.getString();
                assert !value.contains("dev.qph."+"swiftapp");
                assert !value.equals("pvr.intent.action.swift.vst");
            }
        }
        ordered(references(main, handler, "handleStartSwiftApp"), COMPAT+"swiftRequest(",
                server+"->startBodyCalibrateApp(II)V");
        ordered(references(main, server, "startBodyCalibrateApp"), target,
                util+"->isPackageExist(", COMPAT+"swiftPackage(Z)V",
                server+"->jumpToSwiftTipsActivity(", server+"->startSwiftApp(");
        ordered(references(main, util, "isPackageExist"), "Landroid/content/pm/PackageManager;->getPackageInfo(");
        ordered(references(main, util, "isSwiftAppGen2"), target,
                "Landroid/content/pm/PackageManager;->getPackageInfo(");
        ordered(references(main, server, "startSwiftApp"), COMPAT+"launchSwift(");
        ordered(references(main, server, "jumpToSwiftTipsActivity"), "enter_mode",
                intent+"putExtra(Ljava/lang/String;I)", "Landroid/content/Context;->startActivity(");
        for (String entry : List.of("onCreate", "onNewIntent"))
            ordered(references(main, ui, entry), "enter_mode", intent+"getIntExtra(", ui+"->enterMode:I");
        ordered(references(main, ui, "jumpToSwiftApp"), ui+"->enterMode:I", COMPAT+"openSwift(");
        var cancel = references(main, ui, "lambda$onCreate$1");
        ordered(cancel, COMPAT+"swiftCancelled(");
        assert cancel.stream().noneMatch(v -> v.contains("->openSwift(") || v.contains("->jumpToSwiftApp("));
        ordered(references(helper, compat, "openSwift"), COMPAT+"launchSwift(");
        ordered(references(helper, compat, "launchSwift"), target, "com.pvr.swift.MainActivity",
                intent+"setClassName(Ljava/lang/String;Ljava/lang/String;)", "enter_mode",
                intent+"putExtra(Ljava/lang/String;I)", "enter_flag", "enter_app_name",
                "Landroid/content/Context;->startActivity(");
        assert references(helper,compat,"launchSwift").stream()
            .noneMatch(v -> v.contains("SwiftCalibratingTipsActivity") || v.contains("->openSwift("));
        try (var original = new ZipFile(stockPath)) {
            var stock = load(original,"classes.dex");
            for (String name : List.of("startBodyCalibrateApp","jumpToSwiftTipsActivity"))
                assert flow(stock,server,name).equals(flow(main,server,name)) : name;
        } catch (IOException e) { throw new UncheckedIOException(e); }
        System.out.println("PASS: signed Connect preserves stock direct/tips branches, cancellation and calibration mode");
    }
    public static void main(String[] args) throws IOException {
        try (var apk = new ZipFile(args[0])) {
            var main = load(apk, "classes.dex");
            var helper = load(apk, "classes2.dex");
            calibration(main, helper, args.length>1 ? args[1] : "互联_10.6.6.apk");
            var p = references(main, "Lcom/picoxr/streaming/deviceservice/util/AppUtil;", "getProductName");
            ordered(p, KEY, COMPAT+"streamProduct(");
            var d = references(main, "Lm2/f;", "t");
            ordered(d, COMPAT+"installationId(", INFO+"setId(", "Android", INFO+"setOsType(",
                    "ro.pvr.internal.version", COMPAT+"deviceProperty(", INFO+"setVersion(",
                    KEY, COMPAT+"deviceProperty(", INFO+"setName(");
            assert d.stream().noneMatch(s -> s.startsWith(COMPAT+"streamProduct"));
            var product = references(helper, "Ldev/qph/connect/QuestCompat;", "streamProduct");
            ordered(product, KEY, "Ljava/lang/String;->equals(", "PICO 4 Ultra", COMPAT+"deviceProperty(");
            var device = references(helper, "Ldev/qph/connect/QuestCompat;", "deviceProperty");
            ordered(device, KEY, "Landroid/os/Build;->MODEL:", "ro.pvr.internal.version",
                    "Landroid/os/Build$VERSION;->RELEASE:");
            assert !device.contains("PICO 4 Ultra");
            System.out.println("PASS: signed Connect product label separate from name, install ID and Android version");
        }
    }
}
