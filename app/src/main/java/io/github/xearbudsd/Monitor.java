package io.github.xearbudsd;

import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import java.io.IOException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import android.os.*;
import java.util.*;
import xearbudsd.rcsp.*;

public class Monitor extends Service {
    private static final String TAG = "xearbudsd";
    private BluetoothLeScanner scanner;
    private NotificationManager notices;
    private EarbudPopup popup;
    private final ScheduledThreadPoolExecutor batteryWorker = new ScheduledThreadPoolExecutor(1);
    private final Handler main = new Handler(Looper.getMainLooper());
    private BluetoothDevice pendingPair;
    private Model pendingModel;
    private BluetoothSocket batterySocket;
    private boolean destroyed;
    private final Map<String, Seen> nearby = new HashMap<>();
    private static final long MERGE_MS = 5000, QUIET_MS = 60000;
    private static class Seen { long beacon, identity, lastSeen; boolean announced; Model model; }
    private Notification note(String channel, String title, String detail) {
        return new Notification.Builder(this, channel).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(detail).setOnlyAlertOnce(true).build();
    }
    @Override public void onCreate() {
        super.onCreate();
        popup = new EarbudPopup(this);
        notices = getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel("monitor", "Listener", NotificationManager.IMPORTANCE_LOW));
        notices.createNotificationChannel(new NotificationChannel("buds", "Nearby earbuds", NotificationManager.IMPORTANCE_HIGH));
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bondEvents, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(bondEvents, filter);
    }
    private final BroadcastReceiver bondEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(intent.getAction())) {
                if (device != null && intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED) {
                    int pid = getPreferences().getInt(device.getAddress(), -1);
                    Model model = ModelRegistry.find(0x2717, pid);
                    if (model != null) {
                        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
                        long now = SystemClock.elapsedRealtime();
                        nearby.values().removeIf(entry -> now - entry.lastSeen > QUIET_MS);
                        Seen seen = nearby.computeIfAbsent(device.getAddress(), key -> new Seen());
                        seen.lastSeen = now;
                        if (!seen.announced) {
                            seen.announced = true;
                            boolean shown = popup.show(model.name, true, null);
                            if (!shown) notices.notify(device.getAddress(), 2, note("buds", model.name, "Bluetooth audio connected"));
                            android.util.Log.i(TAG, "A2DP connected; popup attached=" + shown);
                        }
                    }
                } else if (device != null && intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_DISCONNECTED) {
                    nearby.remove(device.getAddress());
                }
                return;
            }
            if (device == null || !device.equals(pendingPair)) return;
            int state;
            try {
                state = device.getBondState();
            } catch (SecurityException denied) {
                pendingPair = null;
                pendingModel = null;
                return;
            }
            if (state == BluetoothDevice.BOND_BONDED) {
                Model model = pendingModel;
                pendingPair = null;
                pendingModel = null;
                notices.notify(device.getAddress(), 2, note("buds", model.name, "Bluetooth pairing complete"));
                if (model.matches(0x2717, 0x502B)) probeBattery(device);
            } else if (state == BluetoothDevice.BOND_NONE) {
                pendingPair = null;
                pendingModel = null;
            }
        }
    };
    private final ScanCallback callback = new ScanCallback() {
        @Override public void onScanFailed(int code) {
            android.util.Log.w(TAG, "BLE scan failed: " + code);
            stopSelf();
        }
        @Override public void onScanResult(int type, ScanResult result) {
            ScanRecord record = result.getScanRecord();
            if (record == null) return;
            byte[] id = record.getManufacturerSpecificData(0x1727);
            boolean beacon = record.getManufacturerSpecificData(0x038f) != null;
            Model model = id != null && id.length >= 5 && id[0]==8 && id[1]==3 && id[2]==2
                    ? ModelRegistry.find(0x2717, Hex.u16(id, 3)) : null;
            if (!beacon && model == null) return;
            try {
                BluetoothDevice device = result.getDevice();
                long now = SystemClock.elapsedRealtime();
                nearby.values().removeIf(entry -> now - entry.lastSeen > QUIET_MS);
                Seen seen = nearby.computeIfAbsent(device.getAddress(), key -> new Seen());
                seen.lastSeen = now;
                if (beacon) seen.beacon = now;
                if (model != null) { seen.model = model; seen.identity = now; }
                boolean merged = seen.beacon > 0 && Math.abs(seen.beacon - seen.identity) <= MERGE_MS;
                // The Buds 3 scan response can arrive without its ownership beacon.
                boolean buds3Response = model != null && model.matches(0x2717, 0x502B)
                        && id.length == 10 && result.isConnectable();
                if (seen.model != null && (merged || buds3Response)) {
                    int bondState = device.getBondState();
                    boolean bonded = bondState == BluetoothDevice.BOND_BONDED;
                    Model matched = seen.model;
                    if (bonded && getPreferences().getInt(device.getAddress(), -1) != matched.productId)
                        getPreferences().edit().putInt(device.getAddress(), matched.productId).apply();
                    if (seen.announced || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
                    Runnable pair = bondState == BluetoothDevice.BOND_NONE ? () -> requestPairing(device, matched) : null;
                    boolean shown = popup.show(seen.model.name, bonded, pair);
                    android.util.Log.i(TAG, "Matched " + seen.model.name + "; beacon merged=" + merged
                            + "; bonded=" + bonded + "; popup attached=" + shown);
                    if (!shown)
                        notices.notify(device.getAddress(), 2, note("buds", seen.model.name, "Earbuds detected nearby"));
                    seen.announced = true;
                }
            } catch (SecurityException denied) { stopSelf(); }
        }
    };
    private android.content.SharedPreferences getPreferences() {
        return getSharedPreferences("known_buds", MODE_PRIVATE);
    }
    private void requestPairing(BluetoothDevice device, Model model) {
        try {
            if (pendingPair != null && pendingPair.getBondState() == BluetoothDevice.BOND_BONDING) return;
            if (device.getBondState() != BluetoothDevice.BOND_NONE) return;
            if (device.createBond()) {
                pendingModel = model;
                pendingPair = device;
                return;
            }
        } catch (SecurityException denied) {
            android.util.Log.w(TAG, "Bluetooth permission unavailable for pairing", denied);
        }
        android.widget.Toast.makeText(this, "Could not start Bluetooth pairing", android.widget.Toast.LENGTH_SHORT).show();
    }
    private void probeBattery(BluetoothDevice device) {
        closeSocket(batterySocket);
        try {
            BluetoothSocket socket = device.createRfcommSocketToServiceRecord(
                    UUID.fromString("0000fd2d-0000-1000-8000-00805f9b34fb"));
            batterySocket = socket;
            Runnable timeout = () -> closeSocket(socket);
            main.postDelayed(timeout, 8000);
            batteryWorker.schedule(() -> {
                try (BluetoothSocket link = socket) {
                    link.connect();
                    link.getOutputStream().write(Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 1).encode());
                    Deframer decoder = new Deframer();
                    byte[] buffer = new byte[512];
                    java.io.InputStream input = link.getInputStream();
                    for (int count; (count = input.read(buffer)) != -1;) {
                        List<Frame> frames = new ArrayList<>();
                        decoder.feed(buffer, 0, count, frames);
                        for (Frame frame : frames) {
                            if (frame.isCommand() || frame.opCode != Rcsp.CMD_GET_TARGET_INFO || frame.sn != 1) continue;
                            if (frame.isSuccess()) showBattery(device, TargetInfo.parse(frame.data));
                            else android.util.Log.i(TAG, "RCSP target info returned status " + frame.status);
                            return;
                        }
                    }
                } catch (IOException | SecurityException unavailable) {
                    android.util.Log.i(TAG, "RCSP battery query unavailable", unavailable);
                } finally {
                    main.removeCallbacks(timeout);
                }
            }, 1, TimeUnit.SECONDS);
        } catch (IOException | SecurityException unavailable) {
            android.util.Log.i(TAG, "Could not open RCSP socket", unavailable);
        }
    }

    private void showBattery(BluetoothDevice device, TargetInfo info) {
        if (info.hasIdentity() && !ModelRegistry.buds3().matches(info.vendorId, info.productId)) return;
        String[] parts = {"Left", "Right", "Case"};
        StringJoiner text = new StringJoiner(" · ");
        for (int i = 0; i < Math.min(parts.length, info.batteryLevels.length); i++) {
            int level = info.batteryLevels[i];
            if (level <= 100) text.add(parts[i] + " " + level + "%");
        }
        if (text.length() == 0) return;
        main.post(() -> {
            if (!destroyed) notices.notify(device.getAddress(), 2, note("buds", "Xiaomi Buds 3", text.toString()));
        });
    }

    private static void closeSocket(BluetoothSocket socket) {
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, note("monitor", "xearbudsd", "Listening for nearby earbuds"));
        if (scanner == null) try {
            BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) stopSelf();
            else {
                List<ScanFilter> filters = new ArrayList<>();
                for (int id : new int[]{0x038f,0x1727}) filters.add(new ScanFilter.Builder().setManufacturerData(id,new byte[0]).build());
                scanner.startScan(filters, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(), callback);
            }
        } catch (SecurityException | IllegalStateException unavailable) { stopSelf(); }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy() {
        destroyed = true;
        unregisterReceiver(bondEvents);
        closeSocket(batterySocket);
        batteryWorker.shutdownNow();
        popup.dismiss();
        if (scanner != null) try { scanner.stopScan(callback); } catch (SecurityException | IllegalStateException ignored) { }
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
