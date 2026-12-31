package dev.qph.swift;

import android.app.Application;
import android.content.*;
import android.content.pm.ProviderInfo;
import android.database.*;
import android.net.Uri;
import android.util.Log;
import java.io.File;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

/** Production provider, client, persistence and Platform code on an isolated mock ContentResolver. */
public final class SwiftFitTest {
    private static Application app;
    private static final String KEY="Stature";
    private static final String[] FIELDS={KEY};
    private static final Uri URI=Uri.parse("content://com.pvr.swift.fit/fit_heath_data");

    private static SwiftFitProvider attach(Application host) {
        ProviderInfo info=new ProviderInfo();
        info.packageName=host.getPackageName();
        info.name=SwiftFitProvider.class.getName();
        host.getPackageManager().provider=info;
        SwiftFitProvider provider=new SwiftFitProvider();
        provider.attach(host);
        assert provider.onCreate();
        host.resolver.service=provider;
        return provider;
    }
    private static void anotherProcess(File dir,int expected,int target) throws Exception {
        Process child=new ProcessBuilder(System.getProperty("java.home")+"/bin/java","-ea","-cp",
                System.getProperty("java.class.path"),SwiftFitTest.class.getName(),
                dir.getAbsolutePath(),Integer.toString(expected),Integer.toString(target)).inheritIO().start();
        try {
            assert child.waitFor(30,TimeUnit.SECONDS) && child.exitValue()==0;
        } finally { child.destroyForcibly(); }
    }
    private static void checkScope(SwiftFitProvider service) {
        Uri foreign=Uri.parse("content://com.pvr.pvrfit.provider/fit_heath_data");
        assert service.query(foreign,null,null,FIELDS,null)==null;
        assert service.query(URI,null,null,null,null)==null;
        assert service.query(URI,null,null,new String[]{"Weight"},null)==null;
        assert service.query(URI,new String[]{"Gender"},null,FIELDS,null)==null;
        assert service.query(URI,null,"Stature",FIELDS,null)==null;
        assert service.query(URI,null,null,new String[]{KEY,"Age"},null)==null;
        assert service.query(URI,null,null,FIELDS,"Age")==null;
        ContentValues values=new ContentValues(1);
        values.put(KEY,158);
        assert service.update(foreign,values,null,null)==0;
        assert service.update(URI,values,"overwrite",null)==0;
        assert service.update(URI,values,null,FIELDS)==0;
        assert service.insert(URI,values)==null && service.delete(URI,null,null)==0;
        values.put(KEY,"181");
        assert service.update(URI,values,null,null)==0;
        values.put(KEY,251);
        assert service.update(URI,values,null,null)==0;
        values.put(KEY,176);
        values.put("Age",24);
        assert service.update(URI,values,null,null)==0;
        assert app.broadcasts==0;
    }
    public static void main(String[] args) throws Exception {
        File dir=new File(args[0]);
        app=new Application(dir);
        Platform.init(app);
        assert Platform.hasHeightUi();
        SwiftFitProvider provider=attach(app);
        if (args.length>1) {
            assert Platform.fitnessHeight()==Integer.parseInt(args[1]);
            assert Platform.confirmHeight(args[2])==Integer.parseInt(args[2]);
            assert MatrixCursor.opened==0;
            return;
        }
        checkScope(provider);
        assert Platform.fitnessHeight()==0 && "175".equals(Platform.heightChoice());
        assert app.resolver.reads==2 && app.resolver.writes==0 && !dir.exists();
        for (String s:new String[]{null,"","99","099","251","999","-1"," 180","１７５","NaN","17.5","180\n"})
            assert Platform.confirmHeight(s)==0;
        assert app.resolver.writes==0 && Platform.fitnessHeight()==0;
        assert Platform.confirmHeight("100")==100 && Platform.fitnessHeight()==100;
        assert app.resolver.writes==1 && app.broadcasts==1;
        assert app.broadcast.getPackage().equals(app.getPackageName());
        assert app.broadcast.getAction().equals("external_settings_activity_finish_broadcast_action");
        assert Platform.confirmHeight("250")==250;
        assert Platform.confirmHeight("251")==0 && "250".equals(Platform.heightChoice());
        anotherProcess(dir,250,188);
        assert Platform.fitnessHeight()==188;
        int reads=app.resolver.reads, writes=app.resolver.writes;
        ProviderInfo info=app.getPackageManager().provider;
        for (int mode=0;mode<5;mode++) {
            app.getPackageManager().provider=mode==0 ? null : info;
            info.exported=mode==1;
            info.grantUriPermissions=mode==2;
            info.packageName=mode==3 ? "dev.qph.swiftapp" : app.getPackageName();
            info.name=mode==4 ? "foreign" : SwiftFitProvider.class.getName();
            assert Platform.fitnessHeight()==188;
            assert Platform.confirmHeight("188")==188;
        }
        assert app.resolver.reads==reads && app.resolver.writes==writes;
        attach(app);
        app.resolver.deny=true;
        assert Platform.fitnessHeight()==188;
        assert Platform.confirmHeight("163")==0 && Platform.fitnessHeight()==188;
        app.resolver.deny=false;
        app.denyBroadcast=true;
        assert Platform.confirmHeight("163")==163 && Platform.fitnessHeight()==163;
        assert !Platform.setConfig("fit_stature_cm","1") && Platform.getConfig("fit_stature_cm")==null;
        assert Platform.getConfig(SwiftSettings.LIMIT).equals("2") && Platform.fitnessHeight()==163;
        Path storage=dir.toPath().resolve("qph-swift-options/fit_stature_cm");
        for (byte[] bytes:new byte[][]{{},{1},{(byte)255},{(byte)160,0}}) {
            Files.write(storage,bytes);
            assert Platform.fitnessHeight()==0;
        }
        Application broken=new Application(storage.toFile());
        attach(broken);
        assert SwiftFitProvider.confirm(broken,"188")==0 && broken.broadcasts==0;
        assert SwiftFitProvider.read(broken)==0;
        assert SwiftFitProvider.read(null)==0 && SwiftFitProvider.confirm(null,"160")==0;
        assert !Log.take().matches("(?s).*(188|163|175|250).*");
        assert MatrixCursor.opened==0 && !Platform.supports(2);
        System.out.println("PASS V2 private Fit service: Stature only, 100-250 cm, UI defaults, IPC contract, restart and failure");
    }
}
