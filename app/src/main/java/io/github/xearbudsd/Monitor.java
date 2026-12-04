package io.github.xearbudsd;

import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Intent;
import android.os.*;
import java.util.*;
import xearbudsd.rcsp.*;

public class Monitor extends Service {
    private static final String TAG = "xearbudsd";
    private BluetoothLeScanner scanner;
    private NotificationManager notices;
    private EarbudPopup popup;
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
    }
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
                if (!seen.announced && seen.model != null && seen.beacon > 0 && Math.abs(seen.beacon-seen.identity) <= MERGE_MS) {
                    int bondState = device.getBondState();
                    boolean bonded = bondState == BluetoothDevice.BOND_BONDED;
                    Runnable pair = bondState == BluetoothDevice.BOND_NONE ? () -> requestPairing(device) : null;
                    boolean shown = popup.show(seen.model.name, bonded, pair);
                    android.util.Log.i(TAG, "Matched " + seen.model.name + "; bonded=" + bonded + "; popup shown=" + shown);
                    if (!shown)
                        notices.notify(device.getAddress(), 2, note("buds", seen.model.name, "Earbuds detected nearby"));
                    seen.announced = true;
                }
            } catch (SecurityException denied) { stopSelf(); }
        }
    };
    private void requestPairing(BluetoothDevice device) {
        try {
            if (device.getBondState() != BluetoothDevice.BOND_NONE || device.createBond()) return;
        } catch (SecurityException denied) {
            android.util.Log.w(TAG, "Bluetooth permission unavailable for pairing", denied);
        }
        android.widget.Toast.makeText(this, "Could not start Bluetooth pairing", android.widget.Toast.LENGTH_SHORT).show();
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
        popup.dismiss();
        if (scanner != null) try { scanner.stopScan(callback); } catch (SecurityException | IllegalStateException ignored) { }
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
