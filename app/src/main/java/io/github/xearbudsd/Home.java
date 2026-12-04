package io.github.xearbudsd;

import android.Manifest.permission;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.*;
import java.util.ArrayList;

public class Home extends Activity {
    private TextView status;
    private EarbudPopup preview;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setText("Show a popup when Xiaomi earbuds advertise nearby, even before pairing.");
        layout.addView(status);
        Button start = new Button(this), stop = new Button(this);
        start.setText("Start listening");
        stop.setText("Stop listening");
        layout.addView(start);
        layout.addView(stop);
        Button overlay = new Button(this);
        overlay.setText("Popup permission");
        overlay.setOnClickListener(v -> startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + getPackageName()))));
        layout.addView(overlay);
        Button previewButton = new Button(this);
        previewButton.setText("Preview popup");
        previewButton.setOnClickListener(v -> {
            if (preview == null) preview = new EarbudPopup(this);
            if (!preview.show("Xiaomi Buds 3", false, null)) status.setText("Allow display over other apps to preview the popup.");
        });
        layout.addView(previewButton);
        setContentView(layout);
        start.setOnClickListener(v -> startMonitor());
        stop.setOnClickListener(v -> { stopService(new Intent(this, Monitor.class)); status.setText("Stopped"); });
    }
    @Override protected void onDestroy() {
        if (preview != null) preview.dismiss();
        super.onDestroy();
    }
    private void startMonitor() {
        ArrayList<String> missing = new ArrayList<>();
        for (String p : new String[]{permission.BLUETOOTH_SCAN, permission.BLUETOOTH_CONNECT, permission.POST_NOTIFICATIONS}) {
            if (p.equals(permission.POST_NOTIFICATIONS) && Build.VERSION.SDK_INT < 33) continue;
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), 1);
        else { startForegroundService(new Intent(this, Monitor.class)); status.setText("Monitor requested; see notification for status."); }
    }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code != 1 || results.length == 0) return;
        for (int result : results) if (result != PackageManager.PERMISSION_GRANTED) { status.setText("Permission needed to scan and show notifications."); return; }
        startMonitor();
    }
}
