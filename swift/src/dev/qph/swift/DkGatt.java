package dev.qph.swift;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;

/** Transport inside PvrSwift. The caller owns discovery, user selection and Android bonding. */
public final class DkGatt {
    public interface Listener {
        void state(BluetoothDevice device, boolean connected);
        void info(BluetoothDevice device, String name, String model, String serial,
                String firmware, String hardware, int battery);
        void imu(BluetoothDevice device, byte[] packet);
        default void sample(BluetoothDevice device, int id, DkImu.Sample sample, long fittedNs) {}
        default void calibration(BluetoothDevice device, byte[] parameters) {}
        default void shortPress(BluetoothDevice device) {}
        default void calibrationEnded() {}
        default void modeChanged() {}
    }

    private static final UUID SERVICE = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb");
    private static final UUID WRITE = UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cba");
    private static final UUID NOTIFY = UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cb8");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Context context;
    private final Listener listener;
    private final DkDispatch main = new DkDispatch();
    private final Map<BluetoothDevice, Link> links = new HashMap<>();
    private final Roles<Link> roles = new Roles<>();
    private boolean notifications, vr, calibration;
    private volatile boolean performance;
    private long performanceGeneration;
    private int frequency=-1;
    private volatile int frequencyState=-1;
    private final Runnable calibrationExpiry = () -> setCalibrating(false);
    // Only count sessions for this process. Never log a device address or persistent tracker ID.
    private int sessionCounter, setupFailures, lostLinks, requestedCloses;
    private static final int REPORT_MS = 5000;
    private static final int STALL_WINDOWS = 3;

    public DkGatt(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    /** manufacturer is ScanRecord.getManufacturerSpecificData(0x03c4). */
    public static boolean matches(String name, byte[] manufacturer) {
        return name != null && name.startsWith("Pico Swift")
                && Arrays.equals(manufacturer, new byte[]{0x30, 0x20, 0x10});
    }

    /** True means a connection attempt is in progress or already established. */
    public boolean connect(BluetoothDevice device, int id) {
        return connect(device, id, false);
    }

    boolean connect(BluetoothDevice device, int id, boolean automatic) {
        return connect(device, id, automatic, automatic ? 180000 : 20000);
    }

    boolean connect(BluetoothDevice device, int id, boolean automatic, int connectMs) {
        if (Looper.myLooper() != main.getLooper() || device == null || id < 1 || id > DkImu.MAX_ID)
            return false;
        Link old = links.get(device);
        if (old != null) return old.id == id;
        for (Link entry : links.values()) if (entry.id == id) return false;
        try {
            if (device.getBondState() != BluetoothDevice.BOND_BONDED) return false;
            Link link = new Link(device, id, automatic, connectMs);
            link.gatt = device.connectGatt(context, automatic, link, BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M_MASK, main);
            if (link.gatt == null) return false;
            links.put(device, link);
            Log.i("QphDk", link.label + (automatic ? "waiting for bonded DK" : "connecting"));
            link.waitFor(Phase.CONNECTING);
            return true;
        } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
            Log.w("QphDk", "Cannot begin GATT connection: " + e.getClass().getSimpleName());
            return false;
        }
    }

    public void disconnect(BluetoothDevice device) {
        if (Looper.myLooper() != main.getLooper()) {
            main.post(() -> disconnect(device));
            return;
        }
        Link link = links.get(device);
        if (link != null) link.close(null);
    }

    boolean waitingForAdvertisement(BluetoothDevice device) {
        Link link = links.get(device);
        return link != null && link.automatic && link.phase == Phase.CONNECTING;
    }

    void disconnectAll() {
        endCalibration();
        roles.clear(); // Do not send promotion writes during Bluetooth or application shutdown.
        for (Link link : new ArrayList<>(links.values())) link.close(null);
    }

    // Accessed on the main looper. A change during a write is applied at the next idle boundary.
    void setNotifications(boolean enabled) {
        notifications = enabled;
        refresh();
    }

    // The user's global tracking switch is persistent. A foreground game or
    // calibration can temporarily request the original DK low-latency mode.
    void setVr(boolean running) {
        if (vr == running) return;
        vr = running;
        refresh();
    }

    boolean setCalibrating(boolean running) {
        if (running && announced() < 2) return false;
        if (running) {
            main.removeCallbacks(calibrationExpiry);
            main.postDelayed(calibrationExpiry, 120000);
            if (calibration) return true;
            calibration = true;
        } else {
            if (!calibration) return true;
            endCalibration();
        }
        refresh();
        return true;
    }

    // A VR client may keep both links at latency 0 after expiry. In that
    // case there is no mode change to tell the window to release its XR session.
    private void endCalibration() {
        if (!calibration) return;
        main.removeCallbacks(calibrationExpiry);
        calibration = false;
        listener.calibrationEnded();
    }

    private int announced() {
        int count = 0;
        for (Link link : links.values()) if (link.announced) ++count;
        return count;
    }

    private boolean fast() {
        return (calibration || (vr && notifications)) && announced() >= 2;
    }

    boolean calibrating() { return calibration; }

    /** Requested application policy, matching the stock configuration getter.
     * Negotiated intervals and tracker mode remain independent diagnostics.
     * This does not change PICO system configuration or other Bluetooth clients.
     */
    boolean setPerformance(boolean enabled) {
        if (Looper.myLooper()!=main.getLooper()) return false;
        performance=enabled;
        ++performanceGeneration;
        for (Link link:new ArrayList<>(links.values())) if (link.phase==Phase.READY)
            link.connectionPolicy(link.protocol.latency());
        return true;
    }

    int performanceState() { return performance?1:0; }

    // Stock transactions 27/28 use 0=99, 1=7, 2=0. VR and calibration retain
    // priority over a manual frequency request, as in the original service.
    boolean setFrequency(int value) {
        if (Looper.myLooper()!=main.getLooper() || value<0 || value>2 || announced()==0)
            return false;
        frequency=value;
        refresh();
        changedModes();
        return true;
    }

    int frequencyState() { return frequencyState; }

    private void changedModes() {
        int common=-1;
        boolean first=true;
        for (Link link:links.values()) if (link.announced) {
            int latency=link.phase==Phase.READY ? link.protocol.latency() : -1;
            int value=latency==99?0:latency==7?1:latency==0?2:-1;
            if (first) { common=value;first=false; }
            else if (common!=value) common=-1;
        }
        frequencyState=first?-1:common;
        listener.modeChanged();
    }

    int fastLinks() {
        int count = 0;
        for (Link link : links.values()) if (link.fastReady()) ++count;
        return count;
    }
    boolean fastReady(BluetoothDevice device) {
        Link link = links.get(device);
        return link != null && link.fastReady();
    }

    private void refresh() {
        for (Link link : new ArrayList<>(links.values())) link.reconcile();
    }

    // A tracker must have replied to all initial reads before it can own the master role.
    // A sleeping device in CONNECTING must never force a live device into slave mode.
    static final class Roles<T> {
        private final LinkedHashSet<T> candidates = new LinkedHashSet<>();
        T master() { return candidates.isEmpty() ? null : candidates.iterator().next(); }
        void clear() { candidates.clear(); }
        void join(T link) { candidates.add(link); }
        T remove(T link) {
            boolean lostMaster = master() == link;
            candidates.remove(link);
            return lostMaster ? master() : null;
        }
    }

    // One request at a time. ATT write completion and the tracker reply may arrive in either order.
    static final class Protocol {
        private final byte[][] requests;
        private int index;
        private boolean written, replied;
        String name, model, serial, firmware, hardware;
        int battery = -1;
        byte[] calibration;
        boolean sw097, verifiedFactory;

        Protocol(String address, int id, boolean master) {
            if (id < 1 || id > DkImu.MAX_ID || address == null ||
                    !address.matches("[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}"))
                throw new IllegalArgumentException("Invalid tracker identity");
            byte[] role = {(byte) 0xaa, 3, (byte) (master ? 1 : 0), 0, 0, 0, 0, 0, 0, (byte) id};
            for (int i = 0; i < 6; i++)
                role[3 + i] = (byte) Integer.parseInt(address.substring(i * 3, i * 3 + 2), 16);
            requests = new byte[][] {
                    {(byte) 0xaa, 5, 0}, // read calibration on every new link
                    {(byte) 0xaa, 1, 0},
                    {(byte) 0xaa, 10, 0},
                    role,
                    {(byte) 0xaa, 11, 7, 0}, // global tracking outside a game
                    {(byte) 0xaa, 2, 1, 0}
            };
        }

        boolean ready() { return index == requests.length; }
        byte[] request() { return ready() ? null : requests[index].clone(); }
        int opcode() { return ready() ? -1 : requests[index][1]; }

        // Called before the first role write and when no other request is outstanding.
        // Reuse the same reply/ATT ordering rules for a promotion or UI setting change.
        boolean configure(boolean master, boolean enabled) {
            return configure(master, enabled, false);
        }

        boolean configure(boolean master, boolean enabled, boolean fast) {
            return configure(master,enabled,fast,-1);
        }

        boolean configure(boolean master, boolean enabled, boolean fast, int frequency) {
            byte role = (byte) (master ? 1 : 0);
            byte latency = (byte) (fast ? 0 : frequency==0 ? 99 : frequency==1 ? 7 :
                    frequency==2 && enabled ? 0 : enabled ? 7 : 99);
            byte mode = (byte) (enabled || fast ? 1 : 0);
            if (ready()) {
                if (requests[3][2] != role) index = 3;
                else if (requests[4][2] != latency || requests[5][2] != mode) index = 4;
                else return false;
            } else if (index != 3 || written || replied) {
                throw new IllegalStateException("Swift request in progress");
            }
            requests[3][2] = role;
            requests[4][2] = latency;
            requests[5][2] = mode;
            return true;
        }

        boolean streaming() { return ready() && requests[5][2] == 1; }
        int latency() { return ready() ? requests[4][2] : -1; }

        private static String field(byte[] data, int start, int length) {
            int end = start;
            while (end < start + length && data[end] != 0) end++;
            return new String(data, start, end - start, StandardCharsets.UTF_8).trim();
        }

        // A malformed reply to our current request aborts setup. Other replies cannot advance it.
        boolean reply(byte[] p) {
            if (ready() || replied || p == null || p.length < 2 ||
                    (p[0] & 255) != 0xbb || p[1] != opcode()) return false;
            boolean valid;
            switch (opcode()) {
                case 5:
                    valid = p.length >= 147;
                    if (valid) {
                        verifiedFactory = p.length == 148 && p[2] == 0 && DkImu.checksumOK(p);
                        calibration = Arrays.copyOfRange(p, 3, 147);
                    }
                    break;
                case 1:
                    valid = p.length >= 63;
                    if (valid) {
                        name = field(p, 2, 19);
                        model = field(p, 21, 5);
                        serial = field(p, 26, 17);
                        firmware = field(p, 43, 5);
                        hardware = field(p, 54, 2);
                        valid = name.startsWith("Pico Swift");
                        if ("C2210".equals(model) && "SW097".equals(firmware)) {
                            sw097 = p.length == 64 && DkImu.checksumOK(p);
                            if (!sw097 || !verifiedFactory) calibration = null;
                        }
                    }
                    break;
                case 10:
                    valid = readBattery(p);
                    break;
                case 3:
                    valid = p.length >= 3 && p[2] == 1;
                    break;
                case 11:
                    valid = p.length >= 3 && p[2] == requests[index][2];
                    break;
                case 2:
                    valid = p.length >= 4 && p[2] == requests[index][2] && p[3] == 1;
                    break;
                default:
                    valid = false;
            }
            if (!valid) throw new IllegalArgumentException("Invalid tracker reply");
            replied = true;
            return advance();
        }

        boolean readBattery(byte[] p) {
            if (p.length < 4 || (p[0] & 255) != 0xbb || p[1] != 10 ||
                    (p[2] & 255) > 100) return false;
            battery = p[2] & 255;
            return true;
        }

        boolean writeComplete() {
            if (ready() || written) return false;
            written = true;
            return advance();
        }

        private boolean advance() {
            if (!written || !replied) return false;
            index++;
            written = replied = false;
            return true;
        }
    }

    private enum Phase { CONNECTING, MTU, DISCOVERY, SUBSCRIBE, SETUP, READY, CLOSED }

    private final class Link extends BluetoothGattCallback {
        final BluetoothDevice device;
        final int id;
        final boolean automatic;
        final int connectMs;
        final DkImu decoder;
        final String label = "session=" + (++sessionCounter) + " ";
        final long started = SystemClock.elapsedRealtime();
        DkStreamStats stats;
        DkCadence cadence;
        DkClockStats clockStats;
        DkCaptureStats capture;
        long packets;
        int idleWindows;
        long policyGeneration=-1;
        final Runnable report = new Runnable() {
            @Override public void run() {
                if (stats == null) return;
                // Android can leave GATT in READY with no disconnect callback.
                // Count whole report intervals, so a suspended app does not drop
                // a healthy link just because one timer arrived late on wake.
                if (protocol.latency() != 99 && ++idleWindows >= STALL_WINDOWS) {
                    close("no valid IMU notifications");
                    return;
                }
                reportWindow();
                main.postDelayed(this, REPORT_MS);
            }
        };
        boolean announced;
        final Protocol protocol;
        BluetoothGatt gatt;
        BluetoothGattCharacteristic tx, rx;
        BluetoothGattDescriptor cccd;
        Phase phase;
        final Runnable timeout = () -> close("timeout");

        private void reportWindow() {
            Log.i("QphDk", label + stats.report(SystemClock.elapsedRealtime()));
            Log.i("QphDk", label + decoder.report());
            Log.i("QphDk", label + cadence.report());
            Log.i("QphDk", label + clockStats.report());
            String windows = capture.report(SystemClock.elapsedRealtimeNanos());
            if (windows != null) Log.i("QphDk", label + windows);
        }

        boolean fastReady() {
            return announced && phase == Phase.READY && protocol.latency() == 0 && protocol.streaming();
        }

        Link(BluetoothDevice device, int id, boolean automatic, int connectMs) {
            this.device = device;
            this.id = id;
            this.automatic = automatic;
            this.connectMs = connectMs;
            decoder = new DkImu(id);
            protocol = new Protocol(device.getAddress(), id, false);
        }

        void waitFor(Phase next) {
            boolean leavingReady = announced && phase == Phase.READY && next != Phase.READY;
            if (stats != null && next != Phase.READY) {
                main.removeCallbacks(report);
                reportWindow();
                decoder.resetClock();
                stats = null;
                cadence = null;
                clockStats = null;
                capture = null;
            }
            phase = next;
            if (leavingReady) changedModes();
            main.removeCallbacks(timeout);
            if (next != Phase.READY && next != Phase.CLOSED) {
                // Keep one low power registration through a long power-off.
                // A watchdog still replaces silently lost registrations.
                main.postDelayed(timeout, next == Phase.CONNECTING ? connectMs : 8000);
            }
        }

        void close(String error) {
            if (phase == Phase.CLOSED) return;
            main.removeCallbacks(buttonTimeout);
            if (error != null) Log.w("QphDk", label + error + " at " + phase + " cmd=" + protocol.opcode());
            if (error == null) requestedCloses++;
            else if (announced) lostLinks++;
            else setupFailures++;
            waitFor(Phase.CLOSED);
            Log.i("QphDk", label + "closed durationMs=" + (SystemClock.elapsedRealtime() - started)
                    + " totalPackets=" + packets + " requested=" + (error == null)
                    + " processLosses=" + lostLinks + " setupFailures=" + setupFailures
                    + " requestedCloses=" + requestedCloses);
            boolean wasFast = fast();
            links.remove(device);
            Link promoted = roles.remove(this);
            if (calibration && announced() < 2) endCalibration();
            try { gatt.disconnect(); } catch (RuntimeException ignored) {}
            try { gatt.close(); } catch (RuntimeException ignored) {}
            listener.state(device, false);
            changedModes();
            if (roles.master() != null && wasFast && !fast()) refresh();
            else if (promoted != null) promoted.reconcile();
        }

        @Override public void onServiceChanged(BluetoothGatt source) {
            if (source == gatt) close("GATT service changed");
        }

        boolean current(BluetoothGatt source, Phase expected) {
            return source == gatt && phase == expected;
        }

        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int state) {
            if (source != gatt || phase == Phase.CLOSED) return;
            if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                close("disconnected status=" + status);
                return;
            }
            if (state != BluetoothProfile.STATE_CONNECTED || phase != Phase.CONNECTING) return;
            waitFor(Phase.MTU);
            try {
                if (!gatt.requestMtu(512)) close("MTU request rejected");
            } catch (RuntimeException e) { close("MTU request failed"); }
        }

        @Override public void onMtuChanged(BluetoothGatt source, int mtu, int status) {
            if (!current(source, Phase.MTU)) return;
            Log.i("QphDk", label + "mtu=" + mtu + " status=" + status);
            // The calibration notification carries at least 147 bytes plus the ATT header.
            if (status != BluetoothGatt.GATT_SUCCESS || mtu < 150) {
                close("insufficient MTU");
                return;
            }
            waitFor(Phase.DISCOVERY);
            try {
                if (!gatt.discoverServices()) close("discovery rejected");
            } catch (RuntimeException e) { close("discovery failed"); }
        }

        @SuppressWarnings("deprecation")
        @Override public void onServicesDiscovered(BluetoothGatt source, int status) {
            if (!current(source, Phase.DISCOVERY)) return;
            BluetoothGattService service = source.getService(SERVICE);
            if (status != BluetoothGatt.GATT_SUCCESS || service == null) {
                close("service missing");
                return;
            }
            tx = service.getCharacteristic(WRITE);
            rx = service.getCharacteristic(NOTIFY);
            if (tx == null || rx == null ||
                    (tx.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0 ||
                    (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0 ||
                    (cccd = rx.getDescriptor(CCCD)) == null) {
                close("characteristics missing");
                return;
            }
            waitFor(Phase.SUBSCRIBE);
            try {
                if (!gatt.setCharacteristicNotification(rx, true)) {
                    close("notification rejected");
                    return;
                }
                byte[] value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE.clone();
                boolean ok = Build.VERSION.SDK_INT >= 33
                        ? gatt.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
                        : cccd.setValue(value) && gatt.writeDescriptor(cccd);
                if (!ok) close("CCCD write rejected");
            } catch (RuntimeException e) { close("notification setup failed"); }
        }

        @Override public void onDescriptorWrite(BluetoothGatt source,
                BluetoothGattDescriptor descriptor, int status) {
            if (!current(source, Phase.SUBSCRIBE) || descriptor != cccd) return;
            if (status != BluetoothGatt.GATT_SUCCESS) close("CCCD write failed");
            else send();
        }

        void send() {
            waitFor(Phase.SETUP);
            byte[] bytes = protocol.request();
            if (protocol.opcode() == 11) {
                connectionPolicy(bytes[2]&255);
            }
            try {
                if (!write(bytes)) close("write rejected");
            } catch (RuntimeException e) { close("write failed"); }
        }

        @SuppressWarnings("deprecation")
        boolean write(byte[] bytes) {
            if (Build.VERSION.SDK_INT >= 33)
                return gatt.writeCharacteristic(tx, bytes,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS;
            tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            return tx.setValue(bytes) && gatt.writeCharacteristic(tx);
        }

        // C2210 SW097 AA 12 is an optional RAM subscription. It must never
        // take the IMU out of READY, change roles, or act as a mode reply.
        // One ATT write at a time. A missing subscription reply is harmless.
        boolean armNeeded = true, buttonWrite, buttonTimedOut, expectingAck, armed;
        int lastPress;
        final Runnable buttonTimeout = () -> {
            if (!buttonWrite || phase == Phase.CLOSED) return;
            Log.w("QphDk", label + "button write timeout");
            // Android does not tag a completion with the written value.
            // Do not let a late key write satisfy a subsequent mode write.
            // Healthy streaming can continue while the callback is pending.
            buttonTimedOut = true;
            reconcile();
        };

        void armButton() {
            if (!protocol.sw097 || phase != Phase.READY || !armNeeded || buttonWrite) return;
            armNeeded = false;
            expectingAck = true;
            buttonWrite = true;
            buttonTimedOut = false;
            try {
                if (write(new byte[]{(byte)0xaa, 0x12, 0})) {
                    main.postDelayed(buttonTimeout, 2000);
                    return;
                }
            } catch (RuntimeException ignored) {}
            buttonWrite = expectingAck = false;
            Log.w("QphDk", label + "button subscription unavailable");
        }

        void button(byte[] data) {
            if (!protocol.sw097 || !announced || data.length != 4 || !DkImu.checksumOK(data)) return;
            int n = data[2] & 255;
            if (n == 0) {
                if (!expectingAck) return;
                expectingAck = false;
                armed = true;
                Log.i("QphDk", label + "button subscribed");
                return;
            }
            // The counter may start at 2 or 3 after a reconnect. Firmware
            // clears its subscription and resets to zero on the third press.
            if (!armed || n > 3 || n == lastPress || (lastPress != 3 && n < lastPress)) return;
            lastPress = n;
            if (n == 3) {
                armed = false;
                armNeeded = true;
            }
            listener.shortPress(device);
            if (armNeeded) armButton();
        }

        void connectionPolicy(int trackerLatency) {
            // The original performance switch is a configuration policy. On
            // Quest request the supported LE parameters without modifying the
            // tracker's IMU subscription or its independently selected mode.
            Log.i("QphDk",label+"performancePolicy="+performance+" "+DkConnectionParameters.request(
                    gatt,performance?0:trackerLatency,gatt::requestConnectionPriority));
            policyGeneration=performanceGeneration;
        }

        // Platform callback, absent from the public SDK stub. These are the
        // actual negotiated units, independent from whether a request was accepted.
        public void onConnectionUpdated(BluetoothGatt source,int interval,int latency,int timeout,int status) {
            if (source!=gatt || phase==Phase.CLOSED) return;
            Log.i("QphDk",label+"LE connection updated intervalUnits="+interval+
                    " latency="+latency+" timeoutUnits="+timeout+" status="+status);
        }

        @Override public void onCharacteristicWrite(BluetoothGatt source,
                BluetoothGattCharacteristic ch, int status) {
            if (current(source, Phase.READY) && ch == tx && buttonWrite) {
                main.removeCallbacks(buttonTimeout);
                buttonWrite = false;
                if (status != BluetoothGatt.GATT_SUCCESS) expectingAck = armed = false;
                reconcile();
                return;
            }
            if (!current(source, Phase.SETUP) || ch != tx) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                close("write status=" + status);
                return;
            }
            int cmd = protocol.opcode();
            if (protocol.writeComplete()) next(cmd);
        }

        void next(int completed) {
            if (completed == 10) {
                roles.join(this);
                protocol.configure(roles.master() == this, notifications, fast(),frequency);
                publishInfo();
                listener.calibration(device, protocol.calibration == null ? null : protocol.calibration.clone());
            }
            if (phase != Phase.SETUP) return;
            if (protocol.ready()) {
                waitFor(Phase.READY);
                reconcile();
            } else send();
        }

        void reconcile() {
            if (phase != Phase.READY || (buttonWrite && !buttonTimedOut)) return;
            if (protocol.configure(roles.master() == this, notifications, fast(),frequency)) {
                // Only a required mode/role change needs a new ATT write.
                // If the old transport is still busy recover on a fresh link.
                if (buttonWrite) { close("ATT write stalled"); return; }
                send();
                return;
            }
            // A policy change can arrive after command 11 was sent, while its
            // reply or command 2 is still pending. Apply that change once the
            // tracker finishes setup, even when its own mode stayed unchanged.
            if (policyGeneration!=performanceGeneration) connectionPolicy(protocol.latency());
            if (protocol.streaming() && stats == null) {
                idleWindows = 0;
                stats = new DkStreamStats(SystemClock.elapsedRealtime());
                cadence = new DkCadence(protocol.latency());
                clockStats = new DkClockStats(protocol.latency());
                capture = new DkCaptureStats(protocol.latency(), SystemClock.elapsedRealtimeNanos());
                main.postDelayed(report, REPORT_MS);
            }
            Log.i("QphDk", label + "DK mode acknowledged: master=" + (roles.master() == this)
                    + " imu=" + protocol.streaming() + " latency=" + protocol.latency());
            if (!announced) {
                announced = true;
                listener.state(device, true);
                if (fast() && announced() == 2) refresh();
            }
            changedModes();
            armButton();
        }

        void publishInfo() {
            listener.info(device, protocol.name, protocol.model, protocol.serial, protocol.firmware,
                    protocol.hardware, protocol.battery);
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt source, BluetoothGattCharacteristic ch) {
            onCharacteristicChanged(source, ch, ch.getValue());
        }

        @Override public void onCharacteristicChanged(BluetoothGatt source,
                BluetoothGattCharacteristic ch, byte[] data) {
            if (source != gatt || ch != rx || data == null || data.length < 2) return;
            if (phase == Phase.CLOSED) return;
            if ((data[0] & 255) == 0xbb && data[1] == 0x12) {
                button(data);
                return;
            }
            if (phase == Phase.SETUP) {
                int cmd = protocol.opcode();
                boolean advanced;
                try { advanced = protocol.reply(data); }
                catch (IllegalArgumentException e) {
                    // Only expose the documented status bytes for role and mode writes.
                    int offset = cmd == 3 ? 2 : cmd == 2 ? 3 : -1;
                    String status = offset >= 0 && data.length > offset
                            ? " status=" + (data[offset] & 255) : "";
                    close("bad response length=" + data.length + status);
                    return;
                }
                if (advanced) next(cmd);
            } else if (phase == Phase.READY) {
                if (protocol.readBattery(data)) publishInfo();
                // Count non-control notifications independently from validated DK samples.
                else if (protocol.streaming() && data[0] != 0 && (data[0] & 255) != 0xbb) {
                    long now = SystemClock.elapsedRealtimeNanos();
                    packets++;
                    if (stats != null) stats.received(SystemClock.elapsedRealtime(), data.length);
                    DkImu.Sample sample = decoder.accept(data, now);
                    if (sample != null) {
                        idleWindows = -1; // This interval contains a valid sample.
                        if (cadence != null) cadence.observe(sample);
                        if (capture != null) capture.sample(sample.arrivalNs);
                        long fitted = clockStats == null ? -1 : clockStats.observe(sample, main.delayMs());
                        listener.sample(device, id, sample, fitted);
                    }
                    listener.imu(device, data.clone());
                }
            }
        }
    }
}
