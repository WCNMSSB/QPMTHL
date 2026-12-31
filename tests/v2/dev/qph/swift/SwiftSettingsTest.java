package dev.qph.swift;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static dev.qph.swift.SwiftSettings.*;

/** Exercise the real file implementation from independent Java VMs. */
public final class SwiftSettingsTest {
    private static Process process(File dir, String role) throws IOException {
        return new ProcessBuilder(System.getProperty("java.home")+"/bin/java","-ea","-cp",
                System.getProperty("java.class.path"),SwiftSettingsTest.class.getName(),
                dir.getAbsolutePath(),role).inheritIO().start();
    }
    public static void main(String[] args) throws Exception {
        File dir=new File(args[0]);
        SwiftSettings config=new SwiftSettings(dir);
        if (args.length>1) {
            assert config.read(WEAR).equals("2");
            assert config.read(LIMIT).equals("5");
            if (args[1].equals("service")) {
                for (int i=0;i<80;i++) assert config.write(WAIST,Integer.toString(i%2));
            } else {
                for (int i=0;i<80;i++) {
                    assert config.write(INDEPENDENT,Integer.toString(i%2));
                    assert config.read(WEAR).equals("2");
                    assert config.read(GESTURE).equals("1");
                }
            }
            return;
        }
        assert config.read(WEAR).equals("0");
        assert config.read(WAIST).equals("0");
        assert config.read(LIMIT).equals("2");
        assert config.read("pxr.trackingservice.trackingmode")==null;
        assert config.read("sys_tracking_hand_enable").equals("0");
        assert !config.write("sys_tracking_hand_enable","1");
        assert !config.write("mSwiftCalibState","1");
        assert !config.write("../unknown","1") && config.read("../unknown")==null;
        assert !config.write(null,"1") && !config.write(WEAR,null);
        assert !config.write(LIMIT,"3") && !config.write(LIMIT,"20");
        assert !config.write(WEAR,"7") && !config.write(WAIST,"2");
        assert !config.write(WEAR,"") && !config.write(WEAR,"-1");
        for (int i=0;i<=6;i++) {
            String value=Integer.toString(i);
            assert config.write(WEAR,value);
            assert new SwiftSettings(dir).read(WEAR).equals(value);
        }
        assert config.write(WEAR,"2") && config.write(LIMIT,"5");
        assert config.write(GESTURE,"1") && config.write(DISABLE_STILLNESS,"1");
        Process service=process(dir,"service"), avatar=process(dir,"avatar");
        try {
            assert service.waitFor(30,TimeUnit.SECONDS) && service.exitValue()==0;
            assert avatar.waitFor(30,TimeUnit.SECONDS) && avatar.exitValue()==0;
        } finally {
            service.destroyForcibly();
            avatar.destroyForcibly();
        }
        assert config.read(WAIST).equals("1") && config.read(INDEPENDENT).equals("1");
        assert config.read(DISABLE_STILLNESS).equals("1");
        assert config.read(WEAR).equals("2") && config.read(LIMIT).equals("5");
        assert config.write(WEAR,"0") && config.write(LIMIT,"2");
        assert config.read(WEAR).equals("0") && config.read(LIMIT).equals("2");
        Path root=dir.toPath().resolve("qph-swift-options");
        Files.write(root.resolve(LIMIT),new byte[]{'8'});
        Files.write(root.resolve(WAIST),new byte[]{'1','2'});
        assert config.read(LIMIT).equals("2") && config.read(WAIST).equals("0");
        assert config.write(LIMIT,"5") && config.read(LIMIT).equals("5");
        try (java.util.stream.Stream<Path> listing=Files.list(root)) {
            assert listing.noneMatch(p->p.getFileName().toString().startsWith(".new-"));
        }
        try {
            new SwiftSettings(root.resolve(WEAR).toFile()).write(WAIST,"1");
            throw new AssertionError("invalid option directory accepted");
        } catch (IOException expected) {}
        System.out.println("PASS V2 settings: three processes, wear/waist, 2/5 limits, corruption and isolation");
    }
}
