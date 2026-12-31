package dev.qph.swift;

import java.io.*;
import java.util.*;
import java.util.zip.ZipFile;
import java.util.function.Function;
import org.jf.dexlib2.*;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.*;
import org.jf.dexlib2.iface.instruction.*;
import org.jf.dexlib2.iface.reference.*;

/**
 * Execute the small subset of Dalvik instructions used by the selected PICO
 * click handlers, directly from a packaged DEX. No ART, app install or shell.
 * The test supplies Android objects and leaf calls. Unmodelled instructions,
 * receivers, branches or calls fail the exercise, never imply success.
 */
final class DexReplay {
    static final String UI="com/picovr/picostreamassistant/ui/";
    static final String SW="com/pvr/swift/";
    static final String DS="com/picoxr/streaming/deviceservice/";
    static String shortName(String type) {
        String path=type.substring(1,type.length()-1);
        String simple=path.substring(path.lastIndexOf('/')+1);
        if (path.startsWith("com/pvr/btperipheral/api/") && simple.contains("$")) return path;
        if (simple.equals("Utils") && !path.equals(SW+"utils/Utils")) return path;
        if (path.startsWith(DS+"ui/activity/") && simple.length()==1) return "tips/"+simple;
        if (simple.length()>2 && !simple.equals("MainActivity")) return simple;
        return path.replace(UI,"ui/").replace(SW,"swift/").replace("com/picovr/picostreamassistant/","pc/");
    }
    private final Map<String,ClassDef> types=new HashMap<>();
    final List<String> calls=new ArrayList<>();
    AssertionError problem;
    private static final Function<Object[],Object> IN_DEX=a->{ throw new AssertionError(); };
    private final Map<String,Function<Object[],Object>> bindings=new HashMap<>();
    private final Map<Object,Map<String,Object>> fields=new IdentityHashMap<>();
    final Map<String,java.util.function.Supplier<Object>> constructors=new HashMap<>();
    private final Map<String,Object> statics=new HashMap<>();
    record Item(String name) {
        public String toString() { return name; }
    }
    DexReplay(File apk) throws IOException {
        try (ZipFile zip=new ZipFile(apk);
             var in=new BufferedInputStream(zip.getInputStream(zip.getEntry("classes.dex")))) {
            var dex=DexBackedDexFile.fromInputStream(Opcodes.forApi(29),in);
            for (ClassDef c:dex.getClasses()) {
                String name=shortName(c.getType());
                // Do not resolve a method by a short name if two owners match.
                if (types.containsKey(name)) types.put(name,null);
                else types.put(name,c);
            }
        }
        stub("StringBuilder.append",a->a[0]);
        stub("StringBuilder.toString",a->"log");
        stub("Boolean.valueOf",a->!zero(a[0]));
        stub("Integer.valueOf",a->a[0]);
        stub("System.currentTimeMillis",a->System.currentTimeMillis());
        stub("List.size CopyOnWriteArrayList.size",a->((Collection<?>)a[0]).size());
        stub("List.get",a->((List<?>)a[0]).get(number(a[1])));
        stub("Iterable.iterator",a->((Iterable<?>)a[0]).iterator());
        stub("Iterator.hasNext",a->((Iterator<?>)a[0]).hasNext());
        stub("Iterator.next",a->((Iterator<?>)a[0]).next());
        stub("Collection.isEmpty",a->((Collection<?>)a[0]).isEmpty());
        stub("ConcurrentHashMap.isEmpty",a->((Map<?,?>)a[0]).isEmpty());
        stub("Button.setOnClickListener View.setOnClickListener ImageButton.setOnClickListener ImageView.setOnClickListener",a->{
            var view=(android.view.View)a[0];
            String type=((Item)a[1]).name;
            view.setOnClickListener(v->run(type+".onClick",a[1],v));
            return null;
        });
        stub("Intent.<init>",a->{
            var intent=new android.content.Intent();
            if (a.length==3) {
                String descriptor=(String)a[2];
                intent.setClassName((android.content.Context)a[1],descriptor.substring(1,descriptor.length()-1).replace('/','.'));
            } else if (a.length!=1) throw new AssertionError("Unexpected Intent constructor");
            set(a[0],"intent",intent);
            return null;
        });
        stub("Intent.getIntExtra",a->intent(a[0]).getIntExtra((String)a[1],number(a[2])));
        stub("Intent.getStringExtra",a->intent(a[0]).getStringExtra((String)a[1]));
        stub("Intent.putExtra",a->intent(a[0]).putExtra((String)a[1],number(a[2])));
        stub("Intent.putExtras",a->intent(a[0]).putExtras(intent(a[1])));
        stub("Intent.setAction",a->intent(a[0]).setAction((String)a[1]));
        stub("Intent.setFlags",a->intent(a[0]).setFlags(number(a[1])));
        stub("Intent.addFlags",a->intent(a[0]).addFlags(number(a[1])));
        stub("ComponentName.<init>",a->{ set(a[0],"component",new android.content.ComponentName((String)a[1],(String)a[2])); return null; });
        stub("Intent.setComponent",a->intent(a[0]).setComponent(a[1] instanceof android.content.ComponentName c ?
                c : (android.content.ComponentName)get(a[1],"component")));
        stub("Activity.getIntent",a->((android.app.Activity)a[0]).getIntent());
        stub("Activity.setIntent",a->{ ((android.app.Activity)a[0]).intent=intent(a[1]);return null; });
        stub("Application.startActivity Context.startActivity",a->{
            ((android.content.Context)a[0]).startActivity(intent(a[1]));return null;
        });
        stub("Context.getPackageName",a->((android.content.Context)a[0]).getPackageName());
        stub("Activity.finish",a->{ ((android.app.Activity)a[0]).finishing=true; return null; });
        ignore("Object.<init> StringBuilder.<init> Log.i Log.d Log.w PicoLogUtils.i PicoLogUtils.w");
    }
    android.content.Intent intent(Object value) {
        return value instanceof android.content.Intent i?i:(android.content.Intent)get(value,"intent");
    }
    void stub(String keys,Function<Object[],Object> op) {
        for (String k:keys.split(" +")) bindings.put(k,op);
    }
    void ignore(String keys) { stub(keys,a->null); }
    void value(String keys,Object result) { stub(keys,a->result); }
    void follow(String keys) {
        stub(keys,IN_DEX);
    }
    void set(Object receiver,String key,Object value) {
        Objects.requireNonNull(receiver);
        fields.computeIfAbsent(receiver,k->new HashMap<>()).put(key,value);
    }
    Object get(Object receiver,String key) {
        Map<String,Object> map=fields.get(receiver);
        if (map==null || !map.containsKey(key)) throw new AssertionError("unbound field "+key);
        return map.get(key);
    }
    void global(String key,Object value) { statics.put(key,value); }
    Object constant(String key) { return statics.computeIfAbsent(key,Item::new); }
    int count(String call) { return Collections.frequency(calls,call); }
    private Method method(String key) { return method(key,null); }
    private Method method(String key,MethodReference signature) {
        int sep=key.lastIndexOf('.');
        String owner=key.substring(0,sep), name=key.substring(sep+1);
        ClassDef c=types.get(owner);
        if (c==null) throw new AssertionError("missing or ambiguous class "+owner);
        Method result=null;
        for (Method m:c.getMethods()) if (name.equals(m.getName()) && m.getImplementation()!=null &&
                !AccessFlags.BRIDGE.isSet(m.getAccessFlags()) && (signature==null || signature.equals(m))) {
            if (result!=null) throw new AssertionError("ambiguous: "+key);
            result=m;
        }
        if (result==null) throw new AssertionError(key);
        return result;
    }
    static String key(Reference ref) {
        if (ref instanceof MethodReference m) return shortName(m.getDefiningClass())+"."+m.getName();
        if (ref instanceof FieldReference f) return shortName(f.getDefiningClass())+"."+f.getName();
        if (ref instanceof TypeReference t) return shortName(t.getType());
        return ref.toString();
    }
    // For transitions made by Android lifecycle, PC/network callbacks or UI
    // inflation, check the real binding and order separately from replay.
    void ordered(String method,String... required) {
        int found=0;
        for (Instruction i:method(method).getImplementation().getInstructions()) {
            if (!(i instanceof ReferenceInstruction ri)) continue;
            if (key(ri.getReference()).equals(required[found]) && ++found==required.length) return;
        }
        throw new AssertionError(method+" missing "+required[found]);
    }
    private static int number(Object value) {
        if (value instanceof Boolean b) return b?1:0;
        return ((Number)value).intValue();
    }
    static boolean zero(Object o) {
        return o==null || o instanceof Number n && n.longValue()==0 || Boolean.FALSE.equals(o);
    }
    private static boolean same(Object a,Object b) {
        if (a==b || zero(a) && zero(b)) return true;
        if ((a instanceof Number || a instanceof Boolean) && (b instanceof Number || b instanceof Boolean))
            return number(a)==number(b);
        return false;
    }
    private Object invoke(MethodReference m,Instruction ins,Object[] regs) {
        int size=((VariableRegisterInstruction)ins).getRegisterCount();
        Object[] args=new Object[size];
        if (ins instanceof RegisterRangeInstruction r) {
            System.arraycopy(regs,r.getStartRegister(),args,0,size);
        } else {
            var r=(FiveRegisterInstruction)ins;
            int[] indices={r.getRegisterC(),r.getRegisterD(),r.getRegisterE(),r.getRegisterF(),r.getRegisterG()};
            for (int n=0;n<size;n++) args[n]=regs[indices[n]];
        }
        if (!ins.getOpcode().name().startsWith("INVOKE_STATIC") && zero(args[0]))
            throw new AssertionError("null receiver "+m);
        String k=key(m);
        calls.add(k);
        Function<Object[],Object> job=bindings.get(k);
        if (job==null) throw new AssertionError("unmodelled call "+k+" ("+m+")");
        if (job==IN_DEX) return execute(k,method(k,m),null,args);
        return job.apply(args);
    }
    Object run(String key,Object... args) { return through(key,null,args); }
    // UI setup can have a long, unrelated tail after listener registration.
    // Stop only when that specific call was actually reached and completed.
    Object through(String key,String last,Object... args) {
        return execute(key,method(key),last,args);
    }
    private Object execute(String key,Method method,String last,Object[] args) {
        var impl=method.getImplementation();
        Object[] r=new Object[impl.getRegisterCount()];
        int width=AccessFlags.STATIC.isSet(method.getAccessFlags())?0:1;
        for (var param:method.getParameterTypes()) width+=List.of("J","D").contains(param.toString())?2:1;
        if (width!=args.length) throw new AssertionError(key+" arg registers "+args.length+" != "+width);
        System.arraycopy(args,0,r,r.length-width,width);
        Map<Integer,Instruction> code=new HashMap<>();
        int pc=0;
        for (Instruction op:impl.getInstructions()) {
            code.put(pc,op);
            pc+=op.getCodeUnits();
        }
        pc=0;
        Object result=null;
        int steps=0;
        try {
            while (++steps<3000) {
                var i=Objects.requireNonNull(code.get(pc));
                var op=i.getOpcode();
                int next=pc+i.getCodeUnits();
                int a=i instanceof OneRegisterInstruction x?x.getRegisterA():-1;
                int b=i instanceof TwoRegisterInstruction x?x.getRegisterB():-1;
                int c=i instanceof ThreeRegisterInstruction x?x.getRegisterC():-1;
                int jump=i instanceof OffsetInstruction x?pc+x.getCodeOffset():-1;
                Reference ref=i instanceof ReferenceInstruction x?x.getReference():null;
                switch (op) {
                    case NOP, CHECK_CAST -> { }
                    // Single main-looper thread. No Java monitor scheduling in this model.
                    case MONITOR_ENTER, MONITOR_EXIT -> Objects.requireNonNull(r[a]);
                    case CONST_CLASS -> r[a]=((TypeReference)ref).getType();
                    case CONST_4, CONST_16, CONST, CONST_HIGH16 -> r[a]=((NarrowLiteralInstruction)i).getNarrowLiteral();
                    case CONST_WIDE, CONST_WIDE_16, CONST_WIDE_32, CONST_WIDE_HIGH16 -> r[a]=((WideLiteralInstruction)i).getWideLiteral();
                    case CONST_STRING, CONST_STRING_JUMBO -> r[a]=((StringReference)ref).getString();
                    case MOVE, MOVE_FROM16, MOVE_OBJECT, MOVE_OBJECT_FROM16, MOVE_WIDE, MOVE_WIDE_FROM16 -> r[a]=r[b];
                    case MOVE_RESULT_OBJECT, MOVE_RESULT, MOVE_RESULT_WIDE -> r[a]=result;
                    case IGET_OBJECT, IGET_WIDE, IGET, IGET_BOOLEAN -> r[a]=get(r[b],key(ref));
                    case IPUT_OBJECT, IPUT, IPUT_BOOLEAN, IPUT_WIDE -> set(r[b],key(ref),r[a]);
                    case SGET_OBJECT -> r[a]=constant(key(ref));
                    case SGET, SGET_BOOLEAN, SGET_WIDE -> r[a]=Objects.requireNonNull(statics.get(key(ref)),key(ref));
                    case SPUT_OBJECT, SPUT_WIDE -> global(key(ref),r[a]);
                    case NEW_INSTANCE -> {
                        String type=key(ref);
                        r[a]=constructors.containsKey(type)?constructors.get(type).get():new Item(type);
                    }
                    case FILL_ARRAY_DATA -> {
                        var data=(org.jf.dexlib2.iface.instruction.formats.ArrayPayload)code.get(jump);
                        var array=(Object[])r[a];
                        if (data.getArrayElements().size()!=array.length) throw new AssertionError("array size");
                        data.getArrayElements().toArray(array);
                    }
                    case ARRAY_LENGTH -> r[a]=((Object[])r[b]).length;
                    case NEW_ARRAY -> r[a]=new Object[number(r[b])];
                    case AGET, AGET_OBJECT -> r[a]=((Object[])r[b])[number(r[c])];
                    case APUT, APUT_OBJECT -> ((Object[])r[b])[number(r[c])]=r[a];
                    case AND_INT_2ADDR -> r[a]=number(r[a])&number(r[b]);
                    case ADD_INT_2ADDR -> r[a]=number(r[a])+number(r[b]);
                    case SUB_LONG_2ADDR -> r[a]=((Number)r[a]).longValue()-((Number)r[b]).longValue();
                    case FLOAT_TO_INT -> r[a]=number(r[b]);
                    case AND_INT_LIT8 -> r[a]=number(r[b])&((NarrowLiteralInstruction)i).getNarrowLiteral();
                    case IF_EQZ -> { if (zero(r[a])) next=jump; }
                    case IF_NEZ -> { if (!zero(r[a])) next=jump; }
                    case IF_EQ -> { if (same(r[a],r[b])) next=jump; }
                    case IF_NE -> { if (!same(r[a],r[b])) next=jump; }
                    case IF_GE -> { if (number(r[a])>=number(r[b])) next=jump; }
                    case IF_GT -> { if (number(r[a])>number(r[b])) next=jump; }
                    case IF_LE -> { if (number(r[a])<=number(r[b])) next=jump; }
                    case IF_LT -> { if (number(r[a])<number(r[b])) next=jump; }
                    case IF_GTZ -> { if (number(r[a])>0) next=jump; }
                    case IF_LTZ -> { if (number(r[a])<0) next=jump; }
                    case GOTO, GOTO_16, GOTO_32 -> next=jump;
                    case PACKED_SWITCH, SPARSE_SWITCH -> {
                        for (var e:((SwitchPayload)code.get(jump)).getSwitchElements())
                            if (e.getKey()==number(r[a])) { next=pc+e.getOffset(); break; }
                    }
                    case INVOKE_STATIC, INVOKE_VIRTUAL, INVOKE_DIRECT, INVOKE_INTERFACE, INVOKE_SUPER,
                         INVOKE_STATIC_RANGE, INVOKE_VIRTUAL_RANGE, INVOKE_DIRECT_RANGE, INVOKE_INTERFACE_RANGE ->
                            result=invoke((MethodReference)ref,i,r);
                    case RETURN, RETURN_OBJECT, RETURN_WIDE -> { return r[a]; }
                    case RETURN_VOID -> { if (last!=null) throw new AssertionError("did not reach "+last); return null; }
                    default -> throw new AssertionError("unmodelled "+op);
                }
                if (last!=null && ref instanceof MethodReference && key(ref).equals(last)) return result;
                pc=next;
            }
            throw new AssertionError("loop limit");
        } catch (AssertionError|RuntimeException ex) {
            var fault=new AssertionError(key+" @"+Integer.toHexString(pc*2)+": "+ex.getMessage(),ex);
            if (problem==null) {
                problem=fault;
                // The application catches InvocationTargetException during reflection.
                // Keep the original DEX location available to the test as well.
                System.err.println("Replay failure: "+fault.getMessage());
            }
            throw fault;
        }
    }
}
