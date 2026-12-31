package dev.qph.swift;

import android.app.Activity;
import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import dev.qph.connect.QuestCompat;
import dev.qph.connect.BodyFixture;
import java.io.*;
import java.util.*;
import static dev.qph.swift.OperationTest.click;

/** The test stands in for Android, PC discovery, a successful Windows reply
 * and PSS callbacks. Navigation and button handlers come from the APK. */
final class ConnectClicks {
    final DexReplay d;
    final OperationTest t;
    final Activity desktop=new Activity(), tips=new Activity();
    final Service service=new Service() {
        public String getPackageName() { return "com.picovr.picostreamassistant"; }
    };
    final Object bus=new Object(),router=new Object(),data=new Object(),devices=new Object(),
        displays=new Object(),steam=new Object(),peer=new Object(),events=new Object(),
        toolbar=new Object(),adapter=new Object(),fragment=new Object(),request=new Object();
    final View pcButton=new View(),steamButton=new View(),cancel=new View(),jump=new View();
    final String prefix="PssConstants$ConnectStateType.", vr="PssConstants$SteamVRState.",
        pss="StreamingDeviceService$StreamingServerState.";
    Object active, link;
    boolean installed=true;
    private Object state(String name) { return d.constant(prefix+name); }
    ConnectClicks(File apk,OperationTest t) throws IOException {
        this.t=t;
        d=new DexReplay(apk);
        d.ignore("FragmentActivity.onCreate w2/j.h w2/j.k w2/j.c w2/j.i t2/b.<init> "+
                 "ActivityManager$TaskDescription.<init> Activity.setTaskDescription "+
                 "AppCompatActivity.setContentView q4/c.o q4/c.k ui/MainActivity.setupWifiStrategy "+
                 "ui/MainActivity.addWirelessFragment ui/MainActivity.addWireFragment "+
                 "ui/MainActivity.addPcConnectGuidanceFragment ui/MainActivity.addPhoneConnectGuidanceFragment");
        d.value("Activity.getLayoutInflater AppCompatActivity.getResources ActivityMainBinding.inflate "+
                "ActivityMainBinding.getRoot ActivityDesktopBinding.inflate ActivityDesktopBinding.getRoot "+
                "FragmentActivity.getSupportFragmentManager FragmentManager.beginTransaction "+
                "FragmentTransaction.add q4/c.c u2/g.c r2/b.b r2/b.d",bus);
        d.value("Resources.getString Activity.getString","PICO");
        d.value("FragmentManager.findFragmentByTag",null);
        d.value("AvailableDeviceFragment.newInstance",fragment);
        d.value("DeviceUtil.c",d.constant("DeviceUtil$Type.h"));
        d.value("FragmentTransaction.commit u2/g.h",0);
        d.value("r2/c.i",router);
        d.set(router,"r2/c.a",data);
        d.set(data,"pc/data/b.f",devices);
        d.set(data,"pc/data/b.i",steam);
        d.set(data,"pc/data/b.g",displays);
        d.set(data,"pc/data/b.d",new ArrayDeque<>());
        d.set(data,"pc/data/b.a",new Object());
        d.set(data,"pc/data/b.j",new Object());
        d.set(data,"pc/data/b.l",new Object());
        d.set(displays,"pc/display/a.d",new ArrayDeque<>());
        d.follow("ui/MainActivity.addAvailableDeviceFragment r2/c.l r2/c.B pc/data/b.K");
        d.ordered("AvailableDeviceFragment.onViewCreated","AvailableDeviceRecyclerViewAdapter.<init>",
                "EmptiableRecyclerView.setAdapter");
        d.set(adapter,"AvailableDeviceRecyclerViewAdapter.peerDeviceInfoList",List.of(peer));
        d.value("RecyclerView$ViewHolder.getAdapterPosition",0);
        d.value("AvailableDeviceRecyclerViewAdapter$ViewHolder.access$000",pcButton);
        d.ignore("AvailableDeviceRecyclerViewAdapter.updateStaticView AvailableDeviceRecyclerViewAdapter.updateDynamicView");
        d.follow("ui/adapter/d.<init> AvailableDeviceRecyclerViewAdapter.b "+
                 "AvailableDeviceRecyclerViewAdapter.lambda$onBindViewHolder$1 "+
                 "AvailableDeviceRecyclerViewAdapter.onConnectButtonClicked "+
                 "AvailableDeviceRecyclerViewAdapter.permitSwitchPhoneDevice "+
                 "AvailableDeviceRecyclerViewAdapter.permitSwitchPcDevice "+
                 "AvailableDeviceRecyclerViewAdapter.handleClickItem pc/data/b.y pc/data/b.z j2/b.d");
        d.value("MobileCastManager.l",false);
        d.stub("r2/c.g m2/f.j",a->active);
        Object[] states={state("Idle"),state("Connected"),state("Connecting"),state("Undefined")};
        d.value("PssConstants$ConnectStateType.values",states);
        d.stub("Enum.ordinal",a->{
            int i=Arrays.asList(states).indexOf(a[0]);
            if (i>=0) return i;
            if (a[0]==d.constant("DeviceUtil$Type.h")) return 0;
            int j=List.of("INITIALED","STARTING","STARTED","RELEASING").indexOf(a[0].toString().substring(pss.length()));
            if (j<0) throw new AssertionError(a[0]);
            return j;
        });
        d.run("AvailableDeviceRecyclerViewAdapter$a.<clinit>");
        link=state("Idle");
        d.stub("PeerDeviceInfo.getStateType",a->{ assert a[0]==peer;return link; });
        d.stub("PeerDeviceInfo.setStateType",a->{ assert a[0]==peer;link=a[1];return null; });
        d.stub("m2/f.A",a->{ active=a[1];return null; });
        d.ignore("u2/g.a m2/f.z t2/b.f t2/b.a");
        d.value("PeerDeviceInfo.getDeviceInfo DeviceConnectionWrapper.getPeerDeviceInfo",peer);
        d.value("DeviceInfo.getId","local-pc");
        d.value("PeerDeviceInfo.getConnectionType DeviceConnectionWrapper.getConnectionType",bus);
        d.value("m2/f.o",peer);
        d.value("m2/f.f",true);
        d.value("m2/f.l",t.connect);
        d.value("j2/b.g",d.constant("ApplicationUtil$VersionMatchState.d"));
        d.stub("j2/b.a",a->{ assert a[1]==t.connect && a[2]==peer; return request; });
        d.stub("PssAPi.connectToPeerDevice",a->{ assert a[0]==request && link==state("Connecting");return 0; });
        d.follow("pc/data/b.P pc/display/a.y1 pc/display/a.z1 s2/a.h");
        d.value("ConnectDeviceResponse.getResult",bus);
        d.value("ConnectDeviceResponse.getStateType",state("Connected"));
        d.value("ConnectDeviceResponse.getConfigJsonStr",null);
        d.stub("DeviceInfo.equals",a->a[0]==a[1]);
        d.value("PssResult.getCode PssAPi.getSteamVRState",0);
        d.value("m2/f.p",List.of(peer));
        d.ignore("UniversalInfo.addLinkedCount UpdateDeviceListMsg.<init> m2/r.<init> m2/i.<init> m2/j.<init>"+
                 " m2/k.<init> PssMessage.c pc/data/b.x BaseRequest.<init>");
        d.value("PssMessage.c",request);
        d.value("Collection.stream",bus);
        d.value("Stream.noneMatch Stream.allMatch",true);
        d.value("Stream.anyMatch x2/a.e",false);
        d.value("Queue.add",true);
        d.value("w2/l.a","test-request");
        desktop();
        game();
        calibration();
    }
    private void desktop() {
        d.value("n2/y0.j DesktopActivity.isConnectedDeviceWindows PssDisplay.o",true);
        d.ordered("DesktopActivity.initializeDisplay","Intent.getStringExtra","pc/display/a.d0","DesktopActivity.display");
        d.stub("DesktopActivity.initializeDisplay",a->{
            assert a[0]==desktop && a[1]==desktop.intent && link==state("Connected");
            d.set(desktop,"DesktopActivity.displayTag","primary");
            d.set(desktop,"DesktopActivity.display",displays);
            return null;
        });
        d.value("DesktopToolbarFragment.newInstance",toolbar);
        d.set(toolbar,"DesktopToolbarFragment.binding",bus);
        d.set(bus,"ActivityDesktopBinding.desktopToolbarScreenNameTv",new View());
        d.value("PssDisplay.e",displays);
        d.value("DisplayInfo.getDisplayName","primary");
        d.ignore("TextView.setText");
        d.set(bus,"FragmentDesktopToolbarBinding.desktopToolbarStartSteamvrBtn",steamButton);
        d.follow("DesktopActivity.initializeView DesktopActivity.initializeFragment DesktopActivity$c.<init> "+
                 "DesktopToolbarFragment.setEventCallback ui/i0.<init> DesktopToolbarFragment.d "+
                 "DesktopToolbarFragment.lambda$viewCreatedInternal$0 DesktopActivity.access$600 "+
                 "DesktopActivity.handleClickSteamVR pc/data/b.L0 s2/a.f s2/a.o s2/a.k");
        d.stub("DesktopToolbarFragment$c.d",a->d.run("DesktopActivity$c.d",a));
        d.ignore("DesktopActivity.initializeScreenManagerFragment DesktopActivity.initSurfaceView "+
                 "DesktopActivity.showGuidance DesktopToolbarFragment.setPssDisplay DesktopToolbarFragment.setPlatform "+
                 "DesktopToolbarFragment.setSingleDisplayMode UniversalInfo.setManualToStartSteamVr ui/i.<init>");
        d.value("DesktopActivity.access$500","desktop");
        d.value("m2/f.q",d.constant("PssConstants$VideoCodecType.H265"));
        d.value("pc/display/a.e0",List.of(displays));
        d.ignore("DisplayStreamingRequest.<init> DisplayStreamingRequest.setRequestId "+
                 "DisplayStreamingRequest.setDisplayStreamingParams n2/z.<init> Collection.removeIf");
        d.value("PssAPi.startDisplay",0);
        d.set(steam,"s2/a.d",d.constant(vr+"Connected"));
        d.set(steam,"s2/a.b",true);
        d.stub("s2/a.i",a->{ d.set(steam,"s2/a.d",a[1]);return null; });
        d.stub("PssAPi.startSteamVR",a->{ assert d.get(steam,"s2/a.d")==d.constant(vr+"PrepareStreaming");return 0; });
        d.stub("QuestCompat.steamRequestResult",a->{ assert (int)a[0]==0;QuestCompat.steamRequestResult((int)a[0]);return null; });
    }
    private void game() {
        d.set(events,"DeviceServiceNativeEventHandler.streamingService",new java.lang.ref.WeakReference<>(service));
        d.stub("Reference.get",a->((java.lang.ref.Reference<?>)a[0]).get());
        d.set(service,"StreamingDeviceService.screenOn",true);
        d.set(service,"StreamingDeviceService.deviceServiceNativeEventHandler",events);
        d.set(service,"StreamingDeviceService.streamingServerState",d.constant(pss+"INITIALED"));
        d.set(service,"StreamingDeviceService.gameContext",null);
        d.follow("StreamingDeviceService.onStartStream StreamingDeviceService.startStream "+
                 "StreamingDeviceService.onHandleGameActivity StreamingDeviceService.startNativeGameActivity "+
                 "StreamingGameActivity.checkPssStateValid StreamingDeviceService.getPssState "+
                 "StreamingGameActivity.updateGameContext StreamingDeviceService.updateGameContext");
        d.stub("Service.getApplicationContext Activity.getApplicationContext",a->t.connect);
        d.value("ActivityOptions.makeBasic ActivityOptions.setLaunchDisplayId PicoServiceApplication.getInstance",bus);
        d.value("ActivityOptions.toBundle",new Bundle());
        d.value("PicoServiceApplication.getStreamingDeviceService",service);
        d.ignore("DeviceServiceNativeEventHandler.obtainStreamingMessage GameActivity.onCreate");
        d.global("R$string.pico_connect_name",1);
        d.global("R$drawable.pui_dock_poster",2);
        d.stub("QuestCompat.startGame",a->{
            assert a[0]==service;
            QuestCompat.startGame(service,d.intent(a[1]),(Bundle)a[2]);return null;
        });
        d.stub("QuestCompat.watchVr",a->{
            assert a[0]==t.game && d.get(service,"StreamingDeviceService.gameContext")==t.game;
            QuestCompat.watchVr(t.game);return null;
        });
    }
    private void calibration() {
        d.follow("StreamingDeviceService.startBodyCalibrateApp StreamingDeviceService.jumpToSwiftTipsActivity "+
                 "StreamingDeviceService.startSwiftApp SwiftCalibratingTipsActivity.c SwiftCalibratingTipsActivity.d "+
                 "SwiftCalibratingTipsActivity.lambda$onCreate$0 SwiftCalibratingTipsActivity.lambda$onCreate$1 "+
                 "SwiftCalibratingTipsActivity.jumpToSwiftApp tips/c.<init> tips/d.<init>");
        d.stub("AppUtil.isPackageExist",a->{ assert "com.pvr.swift".equals(a[1]);return installed; });
        d.stub("QuestCompat.swiftRequest",a->{ QuestCompat.swiftRequest();return null; });
        d.stub("QuestCompat.swiftPackage",a->{ QuestCompat.swiftPackage(installed);return null; });
        d.stub("QuestCompat.launchSwift",a->{ QuestCompat.launchSwift((Activity)a[0],(String)a[1],(int)a[2]);return null; });
        d.stub("QuestCompat.openSwift",a->{ QuestCompat.openSwift((Activity)a[0],(int)a[1]);return null; });
        d.stub("QuestCompat.swiftCancelled",a->{ QuestCompat.swiftCancelled();return null; });
        d.value("Activity.getWindow",bus);
        d.ignore("ColorDrawable.<init> Window.setBackgroundDrawable PromptWindow.fitPrompt");
        d.global("R$string.app_name",3);
        d.global("R$layout.activity_swift_calibrating_tips",4);
        d.global("R$id.cancel",5);
        d.global("R$id.jump",6);
        d.stub("AppCompatActivity.findViewById",a->(int)a[1]==5?cancel:jump);
    }
    void launchGame() {
        t.connect.intent=new Intent("android.intent.action.MAIN").addCategory("android.intent.category.LAUNCHER")
            .setClassName(t.connect.getPackageName(),"com.picovr.picostreamassistant.ui.MainActivity");
        d.through("ui/MainActivity.onCreate","ui/MainActivity.addAvailableDeviceFragment",t.connect,null);
        assert d.count("AvailableDeviceFragment.newInstance")==1;
        d.run("AvailableDeviceRecyclerViewAdapter.onBindViewHolder",adapter,new Object(),0);
        click(pcButton);
        assert active==peer && link==state("Connecting") && d.count("PssAPi.connectToPeerDevice")==1;
        d.run("pc/data/b.onConnectDeviceResponse",data,request);
        assert link==state("Connected") && d.count("PssAPi.getSteamVRState")==1;
        // PC supplies a primary display, OS creates its Activity/Fragment.
        desktop.intent=new Intent();
        d.run("DesktopActivity.onCreate",desktop,null);
        d.through("DesktopToolbarFragment.viewCreatedInternal","Button.setOnClickListener",toolbar,new View());
        assert (int)d.run("pc/display/a.I1",displays,List.of(request))==0;
        assert d.count("PssAPi.startDisplay")==1;
        click(steamButton);
        assert d.count("PssAPi.startSteamVR")==1 && d.count("QuestCompat.steamRequestResult")==1;
        d.run("DeviceServiceNativeEventHandler.handleStartStream",events,0);
        assert service.launches.size()==1;
        Intent game=service.launches.get(0);
        assert game.getComponent().getClassName().equals("com.picoxr.streaming.deviceservice.StreamingGameActivity");
        assert "picoxr.pss.ACTION_START_STREAM_VIEW".equals(game.getAction());
        assert "com.oculus.intent.category.VR".equals(game.category);
        t.game.intent=game;
        d.run("StreamingGameActivity.onCreate",t.game,null);
        assert t.game.callback!=null && d.count("QuestCompat.watchVr")==1;
        System.out.println("DEX Connect: launcher -> PC button -> peer request/reply -> display -> SteamVR button -> PSS start -> VR");
    }
    Intent calibrate(boolean prompt,boolean confirm) {
        int before=t.game.launches.size(), apps=t.connect.launches.size();
        int[] flags=BodyFixture.prompt(prompt);
        d.run("DeviceServiceNativeEventHandler.handleStartSwiftApp",events,flags[0],flags[1]);
        if (!installed) {
            assert t.game.launches.size()==before && t.connect.launches.size()==apps;
            return null;
        }
        assert t.game.launches.size()==before+1;
        Intent intent=t.game.launches.get(before);
        if (!prompt) return intent;
        assert intent.getComponent().getClassName().endsWith(".SwiftCalibratingTipsActivity");
        tips.intent=intent;
        tips.finishing=false;
        cancel.click=jump.click=null;
        d.run("SwiftCalibratingTipsActivity.onCreate",tips,null);
        click(confirm?jump:cancel);
        assert tips.finishing && t.connect.launches.size()==apps+(confirm?1:0);
        return confirm?t.connect.launches.get(apps):null;
    }
}
