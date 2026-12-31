package dev.qph.swift;

import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.regex.*;

/** Inflate the ID/type/visibility part of the packaged calibration resources.
 * Density, rendering, focus and input dispatch belong to the Android runtime. */
final class CalibrationLayout extends View {
    private final Map<Integer,View> views=new HashMap<>();
    final Map<View,Integer> visibility;
    final Map<View,String> types;
    private static final Map<Integer,String> CARDS=Map.of(0x26,"splash",0x28,"stand",
            0x27,"squat",0x24,"dynamic",0x29,"tab");
    private static final Pattern ELEMENT=Pattern.compile("^ *E: ([\\w.]+)");
    private static final Pattern ID=Pattern.compile("android:id\\(0x010100d0\\)=@0x([0-9a-f]+)");
    private static final Pattern VISIBLE=Pattern.compile("android:visibility.*\\)0x([0-2])$");
    private static final Pattern INCLUDE=Pattern.compile("A: layout=@0x7f0c00([0-9a-f]{2})$");
    private final File apk;
    CalibrationLayout(File file) throws IOException {
        this(file,"dialog_calibrate",new IdentityHashMap<>(),new IdentityHashMap<>());
    }
    private CalibrationLayout(File file,String name,Map<View,Integer> flags,Map<View,String> kinds) throws IOException {
        visibility=flags;
        types=kinds;
        apk=file;
        Process proc=new ProcessBuilder("aapt","dump","xmltree",apk.getPath(),"res/layout/"+name+".xml").start();
        String tag=null;
        int id=0,visibility=0;
        try (BufferedReader reader=proc.inputReader()) {
            for (String line;(line=reader.readLine())!=null;) {
                Matcher element=ELEMENT.matcher(line),attr=ID.matcher(line),vis=VISIBLE.matcher(line),include=INCLUDE.matcher(line);
                if (element.find()) {
                    if (id!=0) add(tag,id,visibility);
                    tag=element.group(1);
                    id=visibility=0;
                } else if (attr.find()) id=Integer.parseInt(attr.group(1),16);
                else if (vis.find()) visibility=4*Integer.parseInt(vis.group(1));
                else if (include.find()) {
                    assert "include".equals(tag);
                    tag="calibrate_"+Objects.requireNonNull(CARDS.get(Integer.parseInt(include.group(1),16)));
                }
            }
        }
        if (id!=0) add(tag,id,visibility);
        try { if (proc.waitFor()!=0) throw new IOException(name); }
        catch (InterruptedException ex) { throw new IOException(ex); }
    }
    private void add(String type,int id,int flags) throws IOException {
        View v=type.startsWith("calibrate_")?new CalibrationLayout(apk,type,visibility,types):switch (type) {
            case "Button","CheckBox","TextView" -> new TextView();
            case "ImageView" -> new ImageView();
            default -> new View();
        };
        visibility.put(v,flags);
        types.put(v,type);
        if (views.put(id,v)!=null) throw new AssertionError(id);
    }
    public View findViewById(int id) {
        return Objects.requireNonNull(views.get(id),"missing view 0x"+Integer.toHexString(id));
    }
    CalibrationLayout card(int id) { return (CalibrationLayout)findViewById(id); }
    boolean visible(View v) { return visibility.get(v)==0; }
}
