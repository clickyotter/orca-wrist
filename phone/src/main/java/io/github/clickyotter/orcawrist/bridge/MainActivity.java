package io.github.clickyotter.orcawrist.bridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.TextView;
import io.github.clickyotter.orcawrist.protocol.Probe;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int BLUETOOTH_PERMISSIONS = 1;
    private static final int NOTIFICATION_PERMISSION = 2;
    private static final String ASKED_NOTIFICATION = "askedNotification";

    private final Runnable renderOnChange = this::render;
    private final DateFormat dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM,
            DateFormat.MEDIUM, Locale.SIMPLIFIED_CHINESE);
    private TextView status;
    private TextView code;
    private TextView count;
    private TextView time;
    private Button toggle;
    private boolean askedNotification;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        askedNotification = savedState != null && savedState.getBoolean(ASKED_NOTIFICATION);
        setContentView(R.layout.activity_main);
        if (Build.VERSION.SDK_INT >= 35) {
            View root = findViewById(R.id.root);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safeArea = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }

        status = findViewById(R.id.status);
        code = findViewById(R.id.code);
        count = findViewById(R.id.count);
        time = findViewById(R.id.time);
        toggle = findViewById(R.id.toggle);
        toggle.setOnClickListener(view -> {
            if (BridgeStatus.active) {
                startService(new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_STOP));
            } else {
                requestStart();
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        BridgeStatus.observer = renderOnChange;
        render();
    }

    @Override protected void onStop() {
        if (BridgeStatus.observer == renderOnChange) BridgeStatus.observer = null;
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(ASKED_NOTIFICATION, askedNotification);
    }

    private void requestStart() {
        if (!BridgeService.hasBluetoothPermissions(this)) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT}, BLUETOOTH_PERMISSIONS);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotification
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
            askedNotification = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_PERMISSION);
        } else {
            startTest();
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                     int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == BLUETOOTH_PERMISSIONS || requestCode == NOTIFICATION_PERMISSION) {
            if (grantResults.length == 0) return;
            if (BridgeService.hasBluetoothPermissions(this)) requestStart();
            else BridgeStatus.set(R.string.status_permission, false);
        }
    }

    private void startTest() {
        if (BridgeStatus.active) return;
        try {
            // The visible activity can start the service before it attempts foreground promotion.
            startService(new Intent(this, BridgeService.class)
                    .setAction(BridgeService.ACTION_START));
            BridgeStatus.set(R.string.status_starting, true);
        } catch (RuntimeException failure) {
            BridgeStatus.set(BridgeService.hasBluetoothPermissions(this) ? R.string.status_failed
                    : R.string.status_permission, false);
        }
    }

    private void render() {
        status.setText(BridgeStatus.message);
        toggle.setText(BridgeStatus.active ? R.string.stop : R.string.start);
        boolean answered = BridgeStatus.count != 0;
        code.setText(answered ? Probe.format(BridgeStatus.lastCode) : getString(R.string.no_code));
        count.setText(getString(R.string.answer_count, BridgeStatus.count));
        time.setText(getString(R.string.answer_time, answered
                ? dateFormat.format(new Date(BridgeStatus.answeredAt)) : getString(R.string.never)));
    }
}
