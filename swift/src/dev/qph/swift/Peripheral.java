package dev.qph.swift;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-process IPeripheral endpoint for the original PvrSwift Binder proxy.
 * Only selected, system-bonded devices enter the recovery loop. The private
 * foreground service keeps the same owner alive, never a second GATT client.
 */
final class Peripheral extends Binder implements DkGatt.Listener {
    private static final String API="com.pvr.btperipheral.api.IPeripheral";
    private static final String CALLBACK="com.pvr.btperipheral.api.IPeripheralScanCallback";
    private static final String DEVICE="com.pvr.btperipheral.device.";
    private static final String IMU="imu_notify";
    private static final String PERFORMANCE="performance_policy";
    private static final String PAUSED="paused/";
    private static final long[] CACHE_RETRY_MS={2000,8000,30000};
    private final Application context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SharedPreferences ids;
    private final BluetoothAdapter adapter;
    private final DkGatt gatt;
    private final DkPipeline input;
    private DkPipeline.HeadSource headSource;
    private DkPipeline.HeadSource calibrationHead;
    private DkWindowHead windowHead;
    private String preparationError;
    private final Map<String,Unit> devices=new ConcurrentHashMap<>();
    private Unit pending;
    private DkRecovery.Bond bonding;
    private final Runnable checkBond=this::pollBond;
    private boolean active, v1Open, locationWarning;
    private boolean holdingLinks;
    private final Runnable releaseLinks=()->{
        holdingLinks=false;
        if (!v1Open && !active && !optedIn()) suspend();
    };
    private int cacheChecks;
    private boolean checkingCache;
    private final Runnable retryCache=this::restoreLinks;
    private Runnable vrObserver;
    private DkPipeline.MotionSource motionSource;
    private Object handoff;
    private final Runnable expireHandoff=()->{
        handoff=null;
        updateStream();
    };
    private static final long FRESH_NS=500000000L;
    private final Runnable expireSamples=this::checkSamples;
    private int fresh;
    private long preparation;
    private long linkGeneration;
    private String lastInputGate;
    private Object calibrationCapture;
    private BluetoothLeScanner scanner;
    private ScanCallback scan;
    private IBinder observer;
    private final Runnable timeout=this::stopScan;
    private static final class Unit {
        final BluetoothDevice device;
        final String address;
        volatile String name,model="",serial="",firmware="",hardware="";
        volatile int state,battery=-1;
        final DkRecovery recovery=new DkRecovery();
        boolean forgetting;
        double[] parameters;
        DkImu.Sample sample;
        int packets;
        Unit(BluetoothDevice d,String label){device=d;address=d.getAddress();name=label;}
        int bond() {
            try {return device.getBondState();}
            catch (SecurityException e) {return BluetoothDevice.ERROR;}
        }
    }

    Peripheral(Application app) {
        this(app,new DkPipeline(new DkRuntime(app),SystemClock::elapsedRealtimeNanos,
                text->Log.i(Platform.TAG,text)));
    }
    Peripheral(Application app,DkPipeline pipeline) {
        input=pipeline;
        context=app;
        BluetoothManager manager=app.getSystemService(BluetoothManager.class);
        adapter=manager==null?null:manager.getAdapter();
        ids=app.getSharedPreferences("qph_swift_ble",Context.MODE_PRIVATE);
        gatt=new DkGatt(app,this);
        gatt.setNotifications(ids.getBoolean(IMU,false));
        gatt.setPerformance(ids.getBoolean(PERFORMANCE,false));
        attachInterface(null,API);
        // These are protected Android broadcasts, sent by the Bluetooth process on many builds.
        // Keep Swift's own device events private. Recheck the actual adapter and device state.
        IntentFilter filter=new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ctx,Intent i) {
                if (!active) return;
                if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction())) {
                    if (available()) {
                        cacheChecks=0;
                        restoreLinks();
                    } else suspend();
                } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(i.getAction()) && available()) {
                    BluetoothDevice d=i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE,BluetoothDevice.class);
                    if (d==null) return;
                    Unit u=devices.get(d.getAddress());
                    int state=i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,-1);
                    if (u!=null && u==pending) pollBond();
                    else if (state==BluetoothDevice.BOND_NONE && ids.contains(d.getAddress()))
                        unbonded(u!=null?u:new Unit(d,""),i.getIntExtra("android.bluetooth.device.extra.REASON",-1));
                    else if (state==BluetoothDevice.BOND_BONDED && selected(d.getAddress())) {
                        cacheChecks=0;
                        restoreLinks();
                    }
                }
            }
        },filter,Context.RECEIVER_EXPORTED);
        // The original home queries known devices before its first onResume.
        restore();
    }
    private void restore() {
        if (adapter==null || !Platform.allowed(Manifest.permission.BLUETOOTH_CONNECT)) return;
        try {
            for (BluetoothDevice d:adapter.getBondedDevices()) {
                String addr=d.getAddress();
                if (ids.contains(addr)) devices.putIfAbsent(addr,new Unit(d,ids.getString("name/"+addr,"")));
            }
        } catch (SecurityException ignored) {}
    }
    void resume() {
        cancelLinkHold();
        boolean entering=!v1Open;
        v1Open=true;
        active=true;
        cacheChecks=0;
        restoreLinks(entering);
        syncBackground();
    }
    private boolean selected(String address) {
        return ids.contains(address) && !ids.getBoolean(PAUSED+address,false);
    }
    private int selections() {
        int count=0;
        for (Map.Entry<String,?> entry : ids.getAll().entrySet()) {
            String key=entry.getKey();
            if (entry.getValue() instanceof Integer && BluetoothAdapter.checkBluetoothAddress(key)
                    && selected(key)) ++count;
        }
        return count;
    }
    boolean wantsBackground() {
        return adapter!=null && optedIn() && Platform.allowed(Manifest.permission.BLUETOOTH_CONNECT)
                && selections()>0;
    }
    private void syncBackground() {
        DkReconnectService.sync(context,wantsBackground());
    }
    void resumeBackground() {
        if (!wantsBackground()) return;
        cancelLinkHold();
        active=true;
        cacheChecks=0;
        restoreLinks();
    }
    // A VR session may resume previously authorized, bonded DK units only.
    // Pairing, scanning and Android permission requests belong to the V1 UI.
    private void endHandoff() {
        main.removeCallbacks(expireHandoff);
        handoff=null;
    }
    private void holdCalibration() {
        if (vrObserver!=null || !optedIn() || !input.calibrated()) return;
        // Switching from the normal 2D dialog to a game can stop and rebind
        // either activity. Retain only this live pair for a bounded handoff.
        endHandoff();
        handoff=input.sessionToken();
        main.postDelayed(expireHandoff,120000);
        gatt.setVr(true);
    }
    private boolean handingOff() {
        return handoff!=null && handoff==input.sessionToken() && optedIn();
    }
    void motion(DkPipeline.MotionSource source) { motionSource=source; }
    boolean bodyReady() {
        return vrObserver!=null && optedIn() && fresh==2 && input.calibrated() &&
                !gatt.calibrating() && streamState()==2;
    }
    void stream(Runnable observer) {
        // A normal window can still own the same two fast links when Connect
        // stops. Losing the remote head source invalidates its own capture only.
        boolean transition=observer==null || vrObserver==null;
        vrObserver=observer;
        if (observer==null) holdCalibration();
        if (transition && !handingOff() && !(v1Open && gatt.calibrating())) clearSamples();
        if (observer!=null) endHandoff();
        updateStream();
    }
    private boolean optedIn() {
        return Platform.homeVersion()==1 && ids.getBoolean(IMU,false);
    }
    private void updateStream() {
        boolean enabled=optedIn();
        if (holdingLinks && (enabled || Platform.homeVersion()!=1)) {
            cancelLinkHold();
            if (!enabled) suspend();
        }
        if (handoff!=null && !handingOff()) endHandoff();
        boolean requested=(vrObserver!=null || handoff!=null) && enabled;
        gatt.setVr(requested);
        if (!enabled && !v1Open && active) {
            active=false;
            suspend();
        } else if (enabled && !active) {
            active=true;
            restoreLinks();
        }
        syncBackground();
        modeChanged();
    }
    // Negative values distinguish an unselected page, a disabled switch and unavailable BLE.
    int streamState() {
        if (Platform.homeVersion()!=1) return -3;
        if (!ids.getBoolean(IMU,false)) return -2;
        if (!available()) return -1;
        return Math.min(2,gatt.fastLinks());
    }
    int streamSamples() { return Math.min(2,fresh); }
    void heads(DkPipeline.HeadSource source) {
        if (calibrationHead==headSource && source!=headSource) calibrationHead=null;
        headSource=source;
    }
    // Stable application IDs belong to actual selected GATT links, not fast-mode
    // counts or calibrated left/right roles. A single connected unit is reportable.
    int[] streamIds() {
        if (Platform.homeVersion()!=1 || !available()) return new int[0];
        TreeSet<Integer> connected=new TreeSet<>();
        for (Unit u:devices.values()) {
            int id=ids.getInt(u.address,-1);
            if (selected(u.address) && u.state==BluetoothProfile.STATE_CONNECTED
                    && u.bond()==BluetoothDevice.BOND_BONDED && id>=1 && id<=DkImu.MAX_ID)
                if (!connected.add(id)) return new int[0];
        }
        // Duplicate IDs or too many devices must not silently change identity.
        if (connected.size()>12) return new int[0];
        int[] result=new int[connected.size()];
        int i=0;
        for (int id:connected) result[i++]=id;
        return result;
    }
    private boolean fastConsumer() {
        return ((vrObserver!=null || handingOff()) && optedIn()) || (v1Open && gatt.calibrating());
    }
    private void clearSamples() {
        input.stop();
        main.removeCallbacks(expireSamples);
        for (Unit u:devices.values()) u.sample=null;
        fresh=0;
    }
    private void checkSamples() {
        main.removeCallbacks(expireSamples);
        long now=SystemClock.elapsedRealtimeNanos(), remaining=FRESH_NS;
        boolean consumer=fastConsumer();
        Unit a=null,b=null;
        int count=0;
        for (Unit u:devices.values()) {
            if (u.sample==null) continue;
            long age=now-u.sample.arrivalNs;
            if (age<0 || age>=FRESH_NS || !consumer || !gatt.fastReady(u.device) || !selected(u.address)) {
                u.sample=null;
                continue;
            }
            if (count==0) a=u;
            else if (count==1) b=u;
            ++count;
            remaining=Math.min(remaining,FRESH_NS-age);
        }
        // Transport slots never determine left/right. Wait for exactly two
        // connected, selected and bonded units and both real factory blocks.
        if (count==2 && gatt.fastLinks()==2 && a!=null && b!=null && available()
                && a.bond()==BluetoothDevice.BOND_BONDED && b.bond()==BluetoothDevice.BOND_BONDED
                && Platform.homeVersion()==1) {
            int idA=ids.getInt(a.address,-1), idB=ids.getInt(b.address,-1);
            if (idA<idB) input.start(idA,a.parameters,idB,b.parameters);
            else input.start(idB,b.parameters,idA,a.parameters);
        } else input.stop();
        if (gatt.calibrating()) {
            String gate="samples="+count+" fast="+gatt.fastLinks()+" factory="+
                    ((a!=null && a.parameters!=null?1:0)+(b!=null && b.parameters!=null?1:0))+
                    " home="+Platform.homeVersion();
            if (!gate.equals(lastInputGate)) Log.i(Platform.TAG,"DK input gate "+gate);
            lastInputGate=gate;
        } else lastInputGate=null;
        fresh=count;
        if (handoff!=null && !handingOff()) {
            endHandoff();
            gatt.setVr(vrObserver!=null && optedIn());
        }
        if (count>0) main.postDelayed(expireSamples,(remaining+999999L)/1000000L);
        if (vrObserver!=null) vrObserver.run();
    }
    @Override public void modeChanged() {
        if (vrObserver!=null || fresh!=0 || gatt.calibrating()) checkSamples();
    }
    private void publishPerformance() {
        int state=gatt.performanceState();
        try {
            context.sendBroadcast(new Intent("com.pvr.btperipheral.adapter.action.PERFORMANCE_MODE_STATE_CHANGED")
                    .setPackage(context.getPackageName())
                    .putExtra("com.pvr.btperipheral.adapter.extra.STATE",state));
        } catch (RuntimeException unavailable) { Log.w(Platform.TAG,"DK performance event unavailable"); }
    }
    void homeChanged() {
        if (Platform.homeVersion()!=1) {
            v1Open=false;
            releaseHead();
            gatt.setCalibrating(false);
        }
        updateStream();
    }
    void finishCalibration(boolean keep) {
        Runnable finish=()->{
            ++preparation;
            calibrationCapture=null;
            releaseHead();
            if (keep) holdCalibration();
            else {
                endHandoff();
                input.stage(4,null);
                gatt.setVr(vrObserver!=null && optedIn());
            }
            gatt.setCalibrating(false);
        };
        if (Looper.myLooper()==main.getLooper()) finish.run();
        else main.post(finish);
    }
    void completeCalibration(java.util.function.Consumer<DkPipeline.Result> reply) { input.stage(0,reply); }
    int calibrationSamples(int stage) { return input.calibrationSamples(stage); }
    @Override public void calibrationEnded() {
        calibrationCapture=null;
        releaseHead();
    }
    private void releaseHead() {
        calibrationHead=null;
        if (windowHead!=null) windowHead.close();
        windowHead=null;
    }
    private final class CalibrationTicket {
        final long links=linkGeneration;
        final int[] pair=streamIds();
        final Object session=input.sessionToken();
        final Object head=calibrationHead;
    }
    Object calibrationToken() { return new CalibrationTicket(); }
    Object calibrationStageToken() { return calibrationCapture; }
    boolean calibrationCurrent(Object value) {
        if (!(value instanceof Peripheral.CalibrationTicket)) return false;
        CalibrationTicket ticket=(CalibrationTicket)value;
        return ticket.links==linkGeneration && ticket.pair.length==2 &&
                Arrays.equals(ticket.pair,streamIds()) && ticket.session!=null &&
                ticket.session==input.sessionToken() && ticket.head!=null && ticket.head==calibrationHead &&
                (windowHead==null || !windowHead.failed()) && v1Open && gatt.calibrating();
    }
    String calibrationProblem() {
        if (streamIds().length!=2) return "请先连接两只追踪器，再点开始";
        if (!v1Open) return "请回到追踪器页面重试";
        if (preparationError!=null) return preparationError;
        if (input.failed()) return "校准服务启动失败，请检查模块后重试";
        if (!input.ready()) return "追踪器数据中断，请重试";
        if (calibrationHead==null || (windowHead!=null && windowHead.failed()))
            return "未取得头显位置，请确认追踪正常后重试";
        return "校准数据不足，请保持站立后重试";
    }
    private int availableFactoryBlocks() {
        int count=0;
        for (Unit u:devices.values()) {
            if (u.state==BluetoothProfile.STATE_CONNECTED && selected(u.address) &&
                    u.bond()==BluetoothDevice.BOND_BONDED && u.parameters!=null) ++count;
        }
        return count;
    }
    void prepareCalibration(Activity activity,java.util.function.Consumer<Boolean> reply) {
        final long ticket=++preparation;
        releaseHead();
        preparationError=null;
        calibrationCapture=null;
        final long links=linkGeneration;
        final int[] pair=streamIds();
        if (pair.length!=2 || !v1Open || !gatt.setCalibrating(true)) { reply.accept(false); return; }
        // Both setup replies precede READY. No extra IMU frames can repair a
        // bad factory block. Explain the cause instead of waiting 30 seconds.
        if (availableFactoryBlocks()!=2) {
            preparationError="追踪器出厂参数读取异常，请重新连接后重试";
            Log.w(Platform.TAG,"DK calibration rejected factory");
            reply.accept(false);
            return;
        }
        endHandoff();
        gatt.setVr(vrObserver!=null && optedIn());
        if (vrObserver!=null) vrObserver.run();
        if (input.failed()) input.stop();
        final long start=SystemClock.elapsedRealtime();
        Runnable wait=new Runnable() {
            long headStart;
            boolean done;
            Object probing;
            private void fail(String reason) {
                done=true;
                preparationError=reason;
                releaseHead();
                reply.accept(false);
            }
            private boolean connected() {
                return v1Open && gatt.calibrating() && links==linkGeneration && Arrays.equals(pair,streamIds());
            }
            @Override public void run() {
                if (done || ticket!=preparation) return;
                probing=null;
                if (!connected()) { fail("追踪器连接有变化，请重试"); return; }
                checkSamples();
                long now=SystemClock.elapsedRealtime();
                if (input.failed()) { fail("校准服务启动失败，请检查模块后重试"); return; }
                if (!input.ready()) {
                    if (now-start>=6000 && (fresh!=2 || gatt.fastLinks()!=2)) {
                        fail("未收到两只追踪器的数据，请重试"); return;
                    }
                    if (now-start>=30000) {
                        Log.w(Platform.TAG,"DK preparation timeout stage="+input.startupStage());
                        fail("校准服务准备超时，请重试");
                        return;
                    }
                    main.postDelayed(this,100);
                    return;
                }
                // A bound Messenger alone says nothing about the current XR
                // tracking state. Require a real, time-matched reply first.
                if (headStart==0) headStart=now;
                long elapsed=now-headStart;
                if (windowHead==null && (headSource==null || elapsed>=500))
                    windowHead=DkWindowHead.open(activity);
                DkPipeline.HeadSource source=windowHead!=null && !windowHead.failed() ? windowHead : headSource;
                if (elapsed>=5000 || source==null) {
                    fail(headSource==null && windowHead!=null && windowHead.failed()
                            ? "窗口未取得头显位置，请进入互联 VR 后重试"
                            : "未取得头显位置，请确认追踪正常后重试");
                    return;
                }
                Object attempt=new Object();
                probing=attempt;
                Object session=input.sessionToken();
                long stamp=SystemClock.elapsedRealtimeNanos();
                main.postDelayed(this,125);
                source.request(stamp,head->main.post(()->{
                    if (done || probing!=attempt || ticket!=preparation || !connected() ||
                            session==null || session!=input.sessionToken() ||
                            (source!=headSource && source!=windowHead) ||
                            !DkPipeline.validHead(head,stamp)) return;
                    main.removeCallbacks(this);
                    done=true;
                    if (source!=windowHead) releaseHead();
                    calibrationHead=source;
                    reply.accept(true);
                }));
            }
        };
        wait.run();
    }
    private void restoreLinks() { restoreLinks(false); }
    private void restoreLinks(boolean entering) {
        main.removeCallbacks(retryCache);
        checkingCache=false;
        if (!active) return;
        if (!available()) {suspend();return;}
        restore();
        if (observer!=null && scan==null && permitted()) startScan(observer);
        int stored=0;
        for (Unit u:devices.values()) {
            if (u==pending || !selected(u.address)) continue;
            if (u.bond()==BluetoothDevice.BOND_BONDED) {
                ++stored;
                // Returning to V1 should not leave the user looking at a stale
                // 180 s auto-connect or a long retry delay. Preserve direct
                // attempts, handshakes in progress and healthy links.
                if (entering && gatt.waitingForAdvertisement(u.device)) disconnect(u);
                if (u.state==BluetoothProfile.STATE_CONNECTED && !u.recovery.wanted()) u.recovery.start();
                if (entering || !u.recovery.wanted()) connect(u);
            }
            // A just-started adapter may briefly have an empty bond cache. Remove the saved
            // identity only after an explicit BOND_NONE event and a matching getBondState().
            else if (u.state!=0 || u.recovery.wanted()) disconnect(u);
        }
        // Bond enumeration can lag BOOT_COMPLETED or STATE_ON one entry at a
        // time. Do not count an unrelated system bond toward our selections.
        if (stored<selections()) recheckCache();
        else cacheChecks=0;
    }
    private void recheckCache() {
        if (checkingCache || !active) return;
        // Boot, service recreation and adapter recovery can all outlast the
        // first few checks. Keep checking selected bonds at the capped rate.
        checkingCache=main.postDelayed(retryCache,CACHE_RETRY_MS[cacheChecks]);
        if (cacheChecks+1<CACHE_RETRY_MS.length) ++cacheChecks;
    }
    private void missingBond(Unit u) {
        u.recovery.stop();
        main.removeCallbacksAndMessages(u);
        if (!active || !selected(u.address)) return;
        if (!available()) {
            if (!Platform.allowed(Manifest.permission.BLUETOOTH_CONNECT)) syncBackground();
            return;
        }
        if (!checkingCache) cacheChecks=0;
        recheckCache();
    }
    void stopped() {
        v1Open=false;
        DkIdentify.hide();
        releaseHead();
        if (gatt.calibrating()) gatt.setCalibrating(false);
        stopScan();
        // A system pairing dialog may cover the activity. Keep the user's
        // outstanding operation until it resolves, with no new background scan.
        if (!optedIn() && pending==null && !holdingLinks) {
            active=false;
            if (Platform.homeVersion()==1 && streamIds().length>0) {
                // Quest briefly stops the window when switching to Connect.
                // Keep only existing idle links. No scanning, retry or IMU
                // tracking while the global switch is off and V1 is hidden.
                clearSamples();
                main.removeCallbacks(retryCache);
                checkingCache=false;
                for (Unit u:devices.values()) {
                    u.recovery.stop();
                    main.removeCallbacksAndMessages(u);
                    if (u.state!=BluetoothProfile.STATE_CONNECTED) disconnect(u);
                }
                holdingLinks=true;
                main.postDelayed(releaseLinks,30000);
                Log.i(Platform.TAG,"DK idle links held");
            } else suspend();
        }
        syncBackground();
    }
    void destroy() {
        // Android can recreate the activity while its pairing sheet is open.
        // The application owns the one pending request and its bounded timer.
        finishCalibration(input.calibrated());
        stopped();
        if (holdingLinks) suspend();
    }
    private void cancelLinkHold() {
        main.removeCallbacks(releaseLinks);
        holdingLinks=false;
    }
    private void suspend() {
        cancelLinkHold();
        clearSamples();
        main.removeCallbacks(retryCache);
        checkingCache=false;
        stopScan();
        clearBondRequest();
        for (Unit u:devices.values()) {
            u.recovery.stop();
            main.removeCallbacksAndMessages(u);
        }
        gatt.disconnectAll();
        modeChanged();
    }
    private boolean available() {
        return Platform.allowed(Manifest.permission.BLUETOOTH_CONNECT) && Platform.bluetoothEnabled(adapter);
    }
    private boolean permitted() {
        return adapter!=null && Platform.allowed(Manifest.permission.BLUETOOTH_SCAN)
            && Platform.allowed(Manifest.permission.BLUETOOTH_CONNECT)
            && Platform.allowed(Manifest.permission.ACCESS_FINE_LOCATION);
    }
    // Android Parcel writes a present marker followed by the sole field of PeripheralDevice.
    private static void writeDevice(Parcel out,String address) {out.writeInt(1);out.writeString(address);}
    private void callback(int event,String addr,int error) {
        IBinder target=observer;
        if (target==null) return;
        Parcel req=Parcel.obtain(),reply=Parcel.obtain();
        try {
            req.writeInterfaceToken(CALLBACK);
            if (event==1) writeDevice(req,addr); else req.writeInt(error);
            if (target.transact(event,req,reply,0)) reply.readException();
        } catch (RemoteException|RuntimeException e) { Log.w(Platform.TAG,"Scan callback failed",e); }
        finally {req.recycle();reply.recycle();}
    }
    void stopScan() {
        main.removeCallbacks(timeout);
        if (scanner!=null && scan!=null) try {scanner.stopScan(scan);}
        catch (RuntimeException e) {Log.w(Platform.TAG,"Scan was already stopped");}
        scanner=null;scan=null;observer=null;
    }
    private void startScan(IBinder client) {
        if (!v1Open || client==null) return;
        if (scan!=null && client==observer) return;
        stopScan();
        observer=client;
        main.postDelayed(timeout,30000);
        if (!permitted()) {Log.w(Platform.TAG,"Waiting for Bluetooth and location permissions");return;}
        try {
            android.location.LocationManager location=context.getSystemService(android.location.LocationManager.class);
            if (location!=null && !location.isLocationEnabled()) {
                if (!locationWarning) Platform.message("开发版追踪器扫描需要系统定位开关，请在 Quest 设置中开启定位");
                locationWarning=true;
                Log.w(Platform.TAG,"DK scan may be restricted while location is disabled");
            } else locationWarning=false;
            scanner=adapter.getBluetoothLeScanner();
            if (scanner==null) {callback(2,null,ScanCallback.SCAN_FAILED_INTERNAL_ERROR);stopScan();return;}
            scan=new ScanCallback(){
                @Override public void onScanResult(int type,ScanResult result) {
                    if (scan!=this || result==null || result.getScanRecord()==null) return;
                    ScanRecord rec=result.getScanRecord();
                    String name=rec.getDeviceName();
                    if (name==null) {
                        try {name=result.getDevice().getName();}
                        catch(SecurityException denied) {return;}
                    }
                    if (!DkGatt.matches(name,rec.getManufacturerSpecificData(0x03c4))) return;
                    BluetoothDevice bt=result.getDevice();
                    String address=bt.getAddress();
                    devices.putIfAbsent(address,new Unit(bt,name));
                    callback(1,address,0);
                }
                @Override public void onScanFailed(int code) {
                    if (scan==this) {callback(2,null,code);stopScan();}
                }
            };
            ScanFilter filter=new ScanFilter.Builder()
                .setManufacturerData(0x03c4,new byte[]{0x30,0x20,0x10}).build();
            scanner.startScan(Collections.singletonList(filter),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scan);
        } catch (RuntimeException e) {callback(2,null,ScanCallback.SCAN_FAILED_INTERNAL_ERROR);stopScan();}
    }
    private void changed(Unit device,String event,int state) {changed(device,event,state,-1);}
    private void changed(Unit device,String event,int state,int reason) {
        try {
            // Construct the original APK's Parcelable. No class with its name is added by the port.
            Class<?> type=Class.forName("com.pvr.btperipheral.api.PeripheralDevice");
            java.lang.reflect.Constructor<?> make=type.getDeclaredConstructor(String.class);
            make.setAccessible(true);
            Parcelable value=(Parcelable)make.newInstance(device.address);
            Intent i=new Intent(DEVICE+"action."+event).setPackage(context.getPackageName());
            i.putExtra(DEVICE+"extra.DEVICE",value).putExtra(DEVICE+"extra.STATE",state);
            if ("BOND_STATE_CHANGED".equals(event)) i.putExtra(DEVICE+"extra.BOND_STATE",state);
            if (reason>=0) i.putExtra(DEVICE+"extra.UNBOND_REASON",reason);
            if ("BATTERY_LEVEL_CHANGED".equals(event)) i.putExtra(DEVICE+"extra.BATTERY_LEVEL",state);
            context.sendBroadcast(i);
        } catch (ReflectiveOperationException|RuntimeException e) {Log.e(Platform.TAG,"Swift event failed",e);}
    }
    private int reserve(Unit u) {
        int id=ids.getInt(u.address,0);
        if (id>=1 && id<=DkImu.MAX_ID) return id;
        Set<Object> used=new HashSet<>(ids.getAll().values());
        for(int i=1;i<=DkImu.MAX_ID;i++) if (!used.contains(i)) {
            ids.edit().putInt(u.address,i).putString("name/"+u.address,u.name).apply();
            return i;
        }
        return -1;
    }
    private void pair(Unit u) {
        if (pending!=null) {
            if (pending!=u) {
                Platform.message("请先完成上一台追踪器的系统配对");
                changed(u,"BOND_STATE_CHANGED",u.bond());
            }
            return;
        }
        if (!v1Open || !available()) return;
        u.forgetting=false;
        int bond=u.bond();
        if (bond==BluetoothDevice.BOND_BONDED) {bonded(u);return;}
        try {
            if (bond!=BluetoothDevice.BOND_BONDING && !u.device.createBond()) {
                changed(u,"BOND_STATE_CHANGED",u.bond());return;
            }
        } catch (SecurityException e) {changed(u,"BOND_STATE_CHANGED",u.bond());return;}
        pending=u;
        bonding=new DkRecovery.Bond(SystemClock.elapsedRealtime());
        pollBond();
    }
    private void clearBondRequest() {
        main.removeCallbacks(checkBond);
        pending=null;
        bonding=null;
    }
    private void pollBond() {
        Unit u=pending;
        if (u==null) return;
        main.removeCallbacks(checkBond);
        int state=u.bond();
        if (available() && !bonding.finished(state,SystemClock.elapsedRealtime())) {
            main.postDelayed(checkBond,500);
            return;
        }
        clearBondRequest();
        if (state==BluetoothDevice.BOND_BONDED && available()) bonded(u);
        else {
            Log.w(Platform.TAG,"DK system bond incomplete, state="+state);
            changed(u,"BOND_STATE_CHANGED",state);
        }
        if (!v1Open && !optedIn()) {active=false;suspend();}
    }
    private void bonded(Unit u) {
        if (reserve(u)<0) {
            Platform.message("无法分配追踪器编号");
            return;
        }
        changed(u,"BOND_STATE_CHANGED",BluetoothDevice.BOND_BONDED);
        ids.edit().remove(PAUSED+u.address).apply();
        if (v1Open || optedIn()) connect(u);
        syncBackground();
    }
    private void unbonded(Unit u,int reason) {
        if (!ids.contains(u.address) || !available() || u.bond()!=BluetoothDevice.BOND_NONE) return;
        disconnect(u);
        ids.edit().remove(u.address).remove("name/"+u.address).remove(PAUSED+u.address).apply();
        u.forgetting=false;
        u.model=u.serial=u.firmware=u.hardware="";
        changed(u,"BOND_STATE_CHANGED",BluetoothDevice.BOND_NONE,reason);
        syncBackground();
    }
    private void pause(Unit u) {
        if (ids.contains(u.address)) ids.edit().putBoolean(PAUSED+u.address,true).apply();
        disconnect(u);
        if (selections()==0) {
            main.removeCallbacks(retryCache);
            checkingCache=false;
        }
        syncBackground();
    }
    private void connect(Unit u) {
        if (!active || u.forgetting || u.state!=0 || !ids.contains(u.address)
                || ids.getBoolean(PAUSED+u.address,false)) return;
        main.removeCallbacksAndMessages(u);
        u.recovery.start();
        attempt(u);
    }
    private void attempt(Unit u) {
        if (u.state!=0 || !u.recovery.wanted()) return;
        if (!active || u.forgetting || !selected(u.address)) {
            u.recovery.stop();
            return;
        }
        if (!available() || u.bond()!=BluetoothDevice.BOND_BONDED) {missingBond(u);return;}
        u.state=BluetoothProfile.STATE_CONNECTING;
        changed(u,"CONNECTION_STATE_CHANGED",u.state);
        if (!gatt.connect(u.device,ids.getInt(u.address,-1),u.recovery.automatic(),
                u.recovery.connectionTimeoutMs())) state(u.device,false);
    }
    private void disconnect(Unit u) {
        if (u==pending) clearBondRequest();
        u.recovery.stop();
        main.removeCallbacksAndMessages(u);
        gatt.disconnect(u.device);
        if (u.state!=0) state(u.device,false);
    }
    @Override public void state(BluetoothDevice bt,boolean connected) {
        Unit u=devices.get(bt.getAddress());
        if (u==null) return;
        ++linkGeneration;
        u.state=connected?BluetoothProfile.STATE_CONNECTED:BluetoothProfile.STATE_DISCONNECTED;
        if (connected) u.recovery.start();
        else {
            DkIdentify.disconnected(u.address);
            u.battery=-1;
            u.parameters=null;
            u.sample=null;
            u.packets=0;
            if (u.recovery.wanted() && active && available() && u.bond()==BluetoothDevice.BOND_BONDED) {
                long delay=u.recovery.afterLoss();
                if (delay>=0) {
                    main.postDelayed(()->attempt(u),u,delay);
                    Log.i(Platform.TAG,"DK retry in "+delay+" ms");
                }
            } else if (u.recovery.wanted()) missingBond(u);
        }
        Log.i(Platform.TAG,connected?"DK GATT ready":"DK GATT disconnected");
        modeChanged();
        changed(u,"CONNECTION_STATE_CHANGED",u.state);
    }
    @Override public void info(BluetoothDevice bt,String name,String model,String serial,
            String firmware,String hardware,int battery) {
        Unit u=devices.get(bt.getAddress());
        if(u==null) return;
        if(name!=null && !name.isEmpty()) u.name=name;
        u.model=model==null?"":model;
        u.serial=serial==null?"":serial;
        u.firmware=firmware==null?"":firmware;
        u.hardware=hardware==null?"":hardware;
        u.battery=battery;
        if (battery>=0) changed(u,"BATTERY_LEVEL_CHANGED",battery);
    }
    @Override public void calibration(BluetoothDevice bt,byte[] parameters) {
        Unit u=devices.get(bt.getAddress());
        if(u!=null) {
            u.parameters=DkFactory.decode(parameters,"C2210".equals(u.model) && "SW097".equals(u.firmware));
            Log.i(Platform.TAG,u.parameters==null?"DK factory block unusable":
                    DkFactory.emptyTail(u.parameters)?"DK factory block SW097 optional":"DK factory block finite");
        }
    }
    @Override public void shortPress(BluetoothDevice bt) {
        Unit u=devices.get(bt.getAddress());
        if (u==null || !v1Open || !selected(u.address) || u.state!=BluetoothProfile.STATE_CONNECTED
                || u.bond()!=BluetoothDevice.BOND_BONDED) return;
        Log.i(Platform.TAG,DkIdentify.show(u.address)?"DK short press highlighted":"DK short press offscreen");
    }
    @Override public void sample(BluetoothDevice bt,int id,DkImu.Sample sample,long fittedNs) {
        Unit u=devices.get(bt.getAddress());
        if (u==null || !fastConsumer() || !gatt.fastReady(bt) ||
                u.state!=BluetoothProfile.STATE_CONNECTED || !selected(u.address) ||
                ids.getInt(u.address,-1)!=id) return;
        // A watchdog is scheduled on first data, not on every packet. Older
        // clocks and a new fast-mode session must never share a sample.
        boolean first=u.sample==null;
        u.sample=sample;
        if (first) checkSamples();
        input.sample(id,fittedNs,sample,calibrationHead,
                vrObserver!=null && !gatt.calibrating() && ids.getBoolean(IMU,false) ? motionSource : null);
    }
    @Override public void imu(BluetoothDevice bt,byte[] packet) {
        Unit u=devices.get(bt.getAddress());
        if(u!=null && u.state==BluetoothProfile.STATE_CONNECTED && ++u.packets==1)
            Log.i(Platform.TAG,"DK first non-control notification, length="+packet.length);
        // No conversion to a pose without the calibrated PICO sensor input pipeline.
    }
    @Override protected boolean onTransact(int code,Parcel in,Parcel out,int flags) throws RemoteException {
        if(code<4 || code>31 || out==null) return super.onTransact(code,in,out,flags);
        in.enforceInterface(API);
        out.writeNoException();
        if (code==4 || code==5) {
            List<String> list=new ArrayList<>();
            for(Unit u:devices.values()) if (selected(u.address) &&
                (code==4 ? u.bond()==BluetoothDevice.BOND_BONDED : u.state==BluetoothProfile.STATE_CONNECTED))
                list.add(u.address);
            Collections.sort(list);
            out.writeInt(list.size());
            for (String addr:list) writeDevice(out,addr);
        } else if(code==16 || code==17) {
            IBinder cb=in.readStrongBinder();
            boolean accepted=cb!=null && main.post(()->{if(code==16)startScan(cb);else if(cb==observer)stopScan();});
            out.writeInt(accepted?1:0);
        } else if ((code>=6 && code<=15)||code==18||code==19) {
            String addr=in.readInt()==0?null:in.readString();
            Unit u=addr==null?null:devices.get(addr);
            if (code<=10) {
                String value="";
                if(u!=null) {
                    if(code==6)value=u.name;
                    if(code==7)value=u.model;
                    if(code==8)value=u.serial;
                    if(code==9)value=u.firmware;
                    if(code==10)value=u.hardware;
                }
                out.writeString(value);
            } else if(code==11) out.writeInt(u==null?-1:u.battery);
            else if(code==12) out.writeInt(u==null?0:u.state);
            else if(code==13) {
                // This is PvrSwift's own bound list (transaction 4). If a DK
                // was paired in another app the stock UI still needs its Add
                // button. pair() rechecks the real Android state on selection.
                int bond=u==null?BluetoothDevice.BOND_NONE:u.bond();
                out.writeInt(bond==BluetoothDevice.BOND_BONDED && !selected(addr)
                        ? BluetoothDevice.BOND_NONE : bond);
            }
            else if(code==15) {
                if (u!=null) main.post(()->{
                    u.forgetting=true;
                    pause(u);
                    Platform.message("请在 Quest 蓝牙设置中忘记追踪器，系统配对仍会保留至手动移除");
                });
                out.writeInt(0);
            } else {
                // Stock SwiftDataSource also sends transaction 18 from its
                // timer. Only an explicit Add (14) can cancel a manual pause.
                boolean accepted=u!=null && (code==19 || available()) &&
                    (code!=18 || (selected(addr) && u.bond()==BluetoothDevice.BOND_BONDED)) &&
                    main.post(()->{
                        if(code==14) pair(u);
                        else if(code==19) pause(u);
                        else if (!u.recovery.wanted()) connect(u);
                    });
                out.writeInt(accepted?1:0);
            }
        } else if (code==20) {
            int value=in.readInt();
            Integer completed=value==0?DkCalibrationUi.take():null;
            if (completed!=null) out.writeInt(completed);
            else if (value<0 || value>5) out.writeInt(-1);
            else {
                Runnable change=()->{
                    if (value==1 || value>=4) DkCalibrationUi.cancel();
                    if (value==1 && input.failed()) {
                        input.stop();
                        checkSamples();
                    }
                    if (value>=1 && value<=3) calibrationCapture=calibrationToken();
                    else if (value>=4) calibrationCapture=null;
                    input.stage(value,null);
                };
                if (Looper.myLooper()==main.getLooper()) change.run();
                else main.post(change);
                // Only a deferred stock result handler can consume an actual
                // result. An unrelated synchronous stop must never see success.
                out.writeInt(value==0?-1:0);
            }
        } else if (code==22) {
            int value=in.readInt();
            boolean valid=value==0 || value==1;
            if (valid) {
                // Like PeripheralConfigManager this stores the requested switch position.
                // Only the paired link's BB replies can acknowledge the actual device mode.
                ids.edit().putBoolean(IMU,value==1).apply();
                main.post(()->{
                    gatt.setNotifications(ids.getBoolean(IMU,false));
                    updateStream();
                });
            }
            out.writeInt(valid?1:0);
        } else if (code==23) {
            out.writeInt(ids.getBoolean(IMU,false)?1:0);
        } else if (code==24) {
            int value=in.readInt();
            boolean valid=value==0 || value==1;
            // Accept a request, never report calibration success for the transport.
            if (valid && Looper.myLooper()==main.getLooper())
                out.writeInt((value==0 || v1Open) && gatt.setCalibrating(value==1) ? 1 : 0);
            else out.writeInt(valid && main.post(()->{
                if (value==0 || v1Open) gatt.setCalibrating(value==1);
            }) ? 1 : 0);
        } else if (code==25) {
            out.writeInt(ids.getBoolean(PERFORMANCE,false)?1:0);
        } else if (code==26 || code==28) {
            int value=in.readInt();
            boolean valid=code==26 ? value==0 || value==1 : value>=0 && value<=2;
            if (!valid) out.writeInt(0);
            else if (Looper.myLooper()==main.getLooper()) {
                boolean accepted=code==26 ? gatt.setPerformance(value==1) : gatt.setFrequency(value);
                if (code==26 && accepted) {
                    ids.edit().putBoolean(PERFORMANCE,value==1).apply();
                    publishPerformance();
                }
                out.writeInt(accepted?1:0);
            } else {
                if (code==26) ids.edit().putBoolean(PERFORMANCE,value==1).apply();
                out.writeInt(main.post(()->{
                if (code==26) {
                    gatt.setPerformance(value==1);
                    publishPerformance();
                } else gatt.setFrequency(value);
                })?1:0);
            }
        } else if (code==27) {
            out.writeInt(gatt.frequencyState());
        } else if (code==29) {
            // Is the local transport available without reloading the Bluetooth stack?
            out.writeInt(Platform.bluetoothEnabled(adapter) && permitted()?1:0);
        } else {
            // MCU flash and Bluetooth firmware reload require the original PICO hardware.
            out.writeInt(0);
        }
        return true;
    }
}
