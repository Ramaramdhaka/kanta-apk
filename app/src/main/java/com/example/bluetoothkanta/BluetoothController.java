package com.example.bluetoothkanta;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.os.Build;
import android.os.Handler;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Two simultaneous Classic SPP RFCOMM links; independent sender per link. */
final class BluetoothController {
    static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    static final int MAX_LINKS = 2;

    interface Observer { void onChange(String status, int connected, long sent, String log); }
    private static final class Link {
        final BluetoothSocket socket;
        final String label;
        final String address;
        final boolean outgoing;
        final OutputStream output;
        final AtomicBoolean closed = new AtomicBoolean(false);
        Link(BluetoothSocket socket, String label, String address, boolean outgoing) throws IOException {
            this.socket = socket;
            this.label = label;
            this.address = address;
            this.outgoing = outgoing;
            this.output = socket.getOutputStream();
        }
    }

    private final Object lock = new Object();
    private final ArrayList<Link> links = new ArrayList<>();
    private final Set<String> pending = new HashSet<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;
    private final Observer observer;
    private final AtomicReference<String> packet = new AtomicReference<>("WT020.000KG ");
    private final AtomicBoolean transmitting = new AtomicBoolean(false);
    private final AtomicLong frameCount = new AtomicLong(0);
    private final AtomicInteger sendGeneration = new AtomicInteger(0);
    private final AtomicInteger connectionEpoch = new AtomicInteger(0);
    private final StringBuilder log = new StringBuilder();
    private volatile boolean listening = false;
    private volatile boolean shutdown = false;
    private volatile boolean autoReconnect = true;
    private volatile int intervalMs = 100;
    private volatile BluetoothServerSocket server;
    private volatile boolean mayScan;
    private volatile String serviceName = "JG";

    BluetoothController(BluetoothAdapter adapter, Observer observer) {
        this.adapter = adapter;
        this.observer = observer;
        writeLog("JG Nord test • " + Build.MANUFACTURER + " " + Build.MODEL + " • Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ") • secure by default • 2 slots. UUID=" + SPP_UUID);
    }

    void setPacket(String value) { packet.set(value); }
    void setIntervalMs(int value) { intervalMs = value; writeLog("TX interval " + intervalMs + " ms"); }
    void setAutoReconnect(boolean enabled) { autoReconnect = enabled; }
    void setServiceName(String name) { if (name != null && !name.trim().isEmpty()) serviceName = name.trim(); }
    int getActiveCount() { synchronized (lock) { return links.size(); } }
    boolean isSending() { return transmitting.get(); }
    boolean isListening() { return listening; }
    String getLog() { synchronized (lock) { return log.toString(); } }

    private void writeLog(String message) {
        synchronized (lock) {
            log.append(new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date()))
                    .append(" | ").append(message).append('\n');
            if (log.length() > 22000) log.delete(0, log.length() - 16000);
        }
        notifyObserver();
    }
    private void notifyObserver() {
        if (shutdown) return;
        ui.post(() -> {
            final String status, text;
            final int count;
            synchronized (lock) {
                if (shutdown) return;
                count = links.size();
                String current = count > 0 ? ("Connected " + count + "/2")
                        : (listening ? stage : "No receivers connected");
                status = compatibilityTarget == null ? current : "Compat • " + current;
                text = log.toString();
            }
            observer.onChange(status, count, frameCount.get(), text);
        });
    }

    // Serialize SDP registration/teardown. An old accept() can finish after a new WAIT.
    // Only the current generation may publish a socket or schedule a retry.
    private final ExecutorService setup = Executors.newSingleThreadExecutor();
    private static final int RETRIES = 3;
    private int listenId;
    private BluetoothDevice compatibilityTarget;  // service session only, never persisted
    private String stage = "";
    private int retries;

    boolean compatibilityEnabled() {
        synchronized (lock) { return compatibilityTarget != null; }
    }

    String compatibilityLabel() {
        synchronized (lock) { return compatibilityTarget == null ? "" : safeName(compatibilityTarget); }
    }

    /** A mode change is explicit, never a silent security downgrade. */
    boolean setCompatibilityTarget(BluetoothDevice target) {
        synchronized (lock) {
            if (shutdown || !links.isEmpty() || !pending.isEmpty()) return false;
            if (target != null && !bonded(target)) {
                writeLog("Compatibility requires a paired receiver");
                return false;
            }
            stopListeningLocked();
            transmitting.set(false);
            sendGeneration.incrementAndGet();
            connectionEpoch.incrementAndGet();
            compatibilityTarget = target;
        }
        writeLog("WAIT mode: " + (target == null ? "secure" : "compatibility for " + safeName(target))
                + ". Press WAIT on the phone and connect from the POS.");
        return true;
    }

    private static boolean bonded(BluetoothDevice device) {
        try { return device != null && device.getBondState() == BluetoothDevice.BOND_BONDED; }
        catch (SecurityException denied) { return false; }
    }

    private void stopListeningLocked() {
        ++listenId;
        listening = false;
        stage = "";
        BluetoothServerSocket old = server;
        server = null;
        if (old != null) setup.execute(() -> close(old));
    }

    private boolean currentLocked(int id) {
        return !shutdown && listening && id == listenId;
    }

    void waitForIncoming() {
        synchronized (lock) {
            if (shutdown) return;
            try {
                if (adapter == null || !adapter.isEnabled()) { writeLog("WAIT: turn on Bluetooth"); return; }
            } catch (SecurityException denied) {
                writeLog("WAIT: allow Nearby devices permission");
                return;
            }
            if (listening && !links.isEmpty() && server != null) {
                writeLog("WAIT: keeping active SPP connections and listener");
                return;
            }
            boolean restart = listening;
            stopListeningLocked();
            if (compatibilityTarget != null && !bonded(compatibilityTarget)) {
                writeLog("WAIT stopped: pair the selected POS again or turn off Compatibility Mode");
                return;
            }
            retries = 0;
            listening = true;
            stage = "Opening SPP…";
            int id = listenId;
            writeLog("WAIT #" + id + (restart ? " restarting" : " starting")
                    + (compatibilityTarget == null ? " secure" : " compatibility"));
            setup.execute(() -> openListener(id));
        }
    }

    private void openListener(int id) {
        final BluetoothDevice target;
        synchronized (lock) {
            if (!currentLocked(id)) return;
            target = compatibilityTarget;
        }
        try {
            if (target != null && !bonded(target)) throw new SecurityException("Selected POS is not paired");
            BluetoothServerSocket opened = target == null
                    ? adapter.listenUsingRfcommWithServiceRecord(serviceName, SPP_UUID)
                    : adapter.listenUsingInsecureRfcommWithServiceRecord(serviceName, SPP_UUID);
            synchronized (lock) {
                if (!currentLocked(id)) { close(opened); return; }
                server = opened;
                stage = "Waiting for receiver…";
                writeLog("WAIT #" + id + " READY: SPP service opened. Connect from POS.");
            }
            new Thread(() -> acceptIncoming(id, opened, target), "JG-SPP-" + id).start();
        } catch (IOException | RuntimeException failure) {
            listenerFailed(id, "open", failure);
        }
    }

    private void acceptIncoming(int id, BluetoothServerSocket opened, BluetoothDevice target) {
        try {
            while (true) {
                BluetoothSocket socket = opened.accept();
                boolean registered = false;
                try {
                    BluetoothDevice remote = socket.getRemoteDevice();
                    synchronized (lock) {
                        if (!currentLocked(id)) return;
                    }
                    if (target != null && (!target.equals(remote) || !bonded(remote))) {
                        writeLog("WAIT #" + id + " rejected a device outside the selected paired POS");
                        continue;
                    }
                    writeLog("WAIT #" + id + " accepted RFCOMM from " + safeName(remote));
                    registered = register(socket, "Incoming " + safeName(remote), false, id);
                } finally {
                    if (!registered) close(socket);
                }
            }
        } catch (IOException | RuntimeException failure) {
            listenerFailed(id, "accept", failure);
        }
    }

    private void listenerFailed(int id, String operation, Exception failure) {
        synchronized (lock) {
            if (!currentLocked(id)) return; // manual restart, shutdown or mode switch
            stopListeningLocked();
            String error = "WAIT #" + id + " " + operation + " failed: "
                    + failure.getClass().getSimpleName() + " " + failure.getMessage();
            if (retries >= RETRIES || failure instanceof SecurityException) {
                writeLog(error + ". Recovery stopped. Check Bluetooth, pairing and permissions, then tap WAIT.");
                return;
            }
            long delay = 2000L << retries++;
            int next = listenId;
            listening = true;
            stage = "Retrying SPP " + retries + "/" + RETRIES;
            writeLog(error + ". Retry " + retries + "/" + RETRIES + " in " + delay + " ms");
            ui.postDelayed(() -> {
                synchronized (lock) {
                    if (currentLocked(next)) setup.execute(() -> openListener(next));
                }
            }, delay);
        }
    }

    // ACL and pairing events are diagnostic only. They never authorize data transfer.
    void radioEvent(String event, BluetoothDevice device) {
        if (shutdown || (!listening && getActiveCount() == 0)) return;
        writeLog("Radio: " + event + (device == null ? "" : " • " + safeName(device)));
    }

    void discoverableResult(int seconds) {
        writeLog(seconds > 0 ? "Phone discoverable for " + seconds + " s" : "Discoverability not granted");
    }

    private void stopDiscoveryForConnect() {
        if (Build.VERSION.SDK_INT >= 31 && !mayScan) {
            writeLog("Outgoing: scan permission unavailable, skipping cancelDiscovery");
            return;
        }
        try { adapter.cancelDiscovery(); }
        catch (RuntimeException denied) { writeLog("Outgoing: could not stop device discovery"); }
    }

    void allowScan(boolean allowed) { mayScan = allowed; }

    void connect(BluetoothDevice device) {
        connectInternal(device, 0, connectionEpoch.get());
    }

    private void connectInternal(BluetoothDevice device, int attempt, int requestEpoch) {
        if (device == null || shutdown || requestEpoch != connectionEpoch.get()) return;
        final String address;
        try {
            if (adapter == null || !adapter.isEnabled()) { writeLog("Bluetooth OFF"); return; }
            address = device.getAddress();
        }
        catch (SecurityException e) { writeLog("Nearby devices permission required"); return; }
        synchronized (lock) {
            if (shutdown || requestEpoch != connectionEpoch.get()) return;
            if (compatibilityTarget != null) {
                writeLog("Compatibility Mode: use WAIT and initiate from the selected POS");
                return;
            }
            if (links.size() + pending.size() >= MAX_LINKS) { writeLog("Maximum 2 connections; disconnect a receiver first"); return; }
            for (Link l : links) if (l.address.equals(address)) { writeLog("Already connected: " + safeName(device)); return; }
            if (!pending.add(address)) { writeLog("Already connecting: " + safeName(device)); return; }
        }
        writeLog("Outgoing secure: connecting slot " + (getActiveCount() + 1) + " → " + safeName(device)
                + (attempt > 0 ? " retry=" + attempt : ""));
        new Thread(() -> {
            BluetoothSocket socket = null;
            boolean success = false;
            try {
                stopDiscoveryForConnect();
                socket = device.createRfcommSocketToServiceRecord(SPP_UUID);
                socket.connect();
                if (requestEpoch == connectionEpoch.get() && !shutdown) {
                    success = register(socket, "Outgoing " + safeName(device), true, requestEpoch);
                }
            } catch (Exception e) {
                if (requestEpoch == connectionEpoch.get()) writeLog("Outgoing SPP connect failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            } finally {
                synchronized (lock) { if (requestEpoch == connectionEpoch.get()) pending.remove(address); }
                if (!success) {
                    close(socket);
                    // Retrying cannot make a device without an SPP server accept a connection.
                    if (autoReconnect && !shutdown && attempt < 2
                            && requestEpoch == connectionEpoch.get()) {
                        ui.postDelayed(() -> connectInternal(device, attempt + 1, requestEpoch), 3500);
                    }
                }
                notifyObserver();
            }
        }, "JG-Connect-" + address).start();
    }

    private boolean register(BluetoothSocket socket, String label, boolean outgoing, int id) {
        final Link link;
        final int token;
        try {
            String address = socket.getRemoteDevice().getAddress();
            link = new Link(socket, label, address, outgoing);
            synchronized (lock) {
                if (shutdown || (outgoing ? id != connectionEpoch.get() : !currentLocked(id))) return false;
                if (links.size() >= MAX_LINKS) { writeLog("Rejected: both receiver slots occupied"); return false; }
                for (Link l : links) {
                    if (l.address.equals(address)) { writeLog("Rejected: duplicate receiver"); return false; }
                }
                links.add(link);
                if (!outgoing) retries = 0;
                token = transmitting.get() ? sendGeneration.get() : -1;
                writeLog("CONNECTED: " + label + " (" + links.size() + "/2)");
            }
        } catch (Exception e) { writeLog("Cannot open SPP streams: " + e.getMessage()); return false; }
        watch(link);
        if (token != -1) launchSender(link, token);
        return true;
    }

    private void watch(Link link) {
        new Thread(() -> {
            byte[] b = new byte[128];
            try {
                InputStream in = link.socket.getInputStream();
                while (!shutdown && !link.closed.get()) {
                    int n = in.read(b);
                    if (n < 0) { removeLink(link, "Remote closed SPP (EOF)"); return; }
                    if (n > 0) writeLog("RX from " + link.label + ": " + n + " bytes");
                }
            } catch (Exception e) {
                removeLink(link, "SPP read closed: " + e.getMessage());
            }
        }, "JG-Watch-" + link.address).start();
    }

    void startSending() {
        if (packet.get() == null) { writeLog("Enter a valid weight before START"); return; }
        List<Link> all;
        final int token;
        synchronized (lock) {
            if (shutdown) return;
            if (!transmitting.compareAndSet(false, true)) { writeLog("Already sending"); return; }
            frameCount.set(0);
            token = sendGeneration.incrementAndGet();
            all = new ArrayList<>(links);
        }
        for (Link l : all) launchSender(l, token);
        writeLog("START: " + intervalMs + " ms, 12 bytes per frame. Receivers=" + all.size());
        if (all.isEmpty()) {
            writeLog("START armed. Waiting for an SPP connection from the POS.");
        }
    }

    private void launchSender(Link link, int token) {
        new Thread(() -> {
            boolean first = true;
            while (!shutdown && !link.closed.get() && transmitting.get() && sendGeneration.get() == token) {
                String data = packet.get();
                try {
                    if (data != null) {
                        link.output.write(data.getBytes(StandardCharsets.US_ASCII));
                        long count = frameCount.incrementAndGet();
                        if (first) {
                            first = false;
                            writeLog("TX: first 12-byte write completed for " + link.label);
                        } else if (count % 20 == 0) notifyObserver();
                    }
                    SystemClock.sleep(intervalMs);
                } catch (Exception e) {
                    removeLink(link, "TX failed: " + e.getMessage());
                    return;
                }
            }
        }, "JG-TX-" + link.address).start();
    }

    void stopSending() {
        transmitting.set(false);
        sendGeneration.incrementAndGet();
        writeLog("STOP: transmission paused; connections stay open");
    }

    private void removeLink(Link link, String reason) {
        if (!link.closed.compareAndSet(false, true)) return;
        synchronized (lock) { links.remove(link); }
        close(link.socket);
        writeLog("DISCONNECTED " + link.label + ": " + reason);
        // Do not reconnect without user consent after a manual disconnect.
        // Manual CONNECT can reconnect a closed remote link, and WAIT remains active.
    }

    void disconnectAll() {
        List<Link> old;
        synchronized (lock) {
            connectionEpoch.incrementAndGet();
            transmitting.set(false);
            sendGeneration.incrementAndGet();
            stopListeningLocked();
            old = new ArrayList<>(links);
            links.clear();
            pending.clear();
        }
        for (Link l : old) { l.closed.set(true); close(l.socket); }
        writeLog("Disconnected all receivers / stopped WAIT");
    }

    void shutdown() {
        synchronized (lock) { if (shutdown) return; shutdown = true; }
        disconnectAll();
        setup.shutdown();
    }

    private static String safeName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return (name == null || name.isEmpty()) ? "Unnamed device" : name.replace('\n',' ').replace('\r',' ');
        } catch (SecurityException e) { return "Unknown device"; }
    }
    private static void close(BluetoothSocket s) {
        try { if (s != null) s.close(); } catch (IOException ignored) { }
    }
    private static void close(BluetoothServerSocket s) {
        try { if (s != null) s.close(); } catch (IOException ignored) { }
    }
}
