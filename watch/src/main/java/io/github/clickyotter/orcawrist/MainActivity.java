package io.github.clickyotter.orcawrist;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import java.util.ArrayList;

public final class MainActivity extends Activity implements BleProbe.Listener {
    private static final int REQUEST_BLE_PERMISSIONS = 1;
    private TextView status;
    private TextView detail;
    private Button start;
    private BleProbe probe;
    private boolean visible;
    private boolean requestingPermission;

    private final BroadcastReceiver bluetoothState = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                    probe.bluetoothOff();
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);
        detail = findViewById(R.id.detail);
        start = findViewById(R.id.start);
        probe = new BleProbe(this, this);
        start.setOnClickListener(view -> onStartClicked());
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(bluetoothState, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(bluetoothState, filter);
        }
        visible = true;
    }

    @Override
    protected void onStop() {
        visible = false;
        unregisterReceiver(bluetoothState);
        probe.cancel();
        super.onStop();
    }

    private void onStartClicked() {
        if (!visible || requestingPermission || probe.isRunning()) {
            return;
        }
        String[] missing = missingPermissions();
        if (missing.length > 0) {
            requestingPermission = true;
            showProgress(R.string.requesting_permission);
            requestPermissions(missing, REQUEST_BLE_PERMISSIONS);
        } else {
            beginTest();
        }
    }

    private String[] missingPermissions() {
        String[] required = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        ArrayList<String> missing = new ArrayList<>();
        for (String permission : required) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                missing.add(permission);
            }
        }
        return missing.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_BLE_PERMISSIONS) {
            return;
        }
        requestingPermission = false;
        if (missingPermissions().length > 0) {
            showFailure(permissionError());
        } else if (visible) {
            beginTest();
        } else {
            showFailure(R.string.cancelled);
        }
    }

    static int permissionError() {
        return Build.VERSION.SDK_INT >= 31 ? R.string.nearby_permission_required
                : R.string.location_permission_required;
    }

    private void beginTest() {
        if (Build.VERSION.SDK_INT < 31 && !locationEnabled()) {
            showFailure(R.string.location_off);
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        probe.start();
    }

    @SuppressWarnings("deprecation")
    private boolean locationEnabled() {
        if (Build.VERSION.SDK_INT >= 28) {
            LocationManager manager = getSystemService(LocationManager.class);
            return manager != null && manager.isLocationEnabled();
        }
        return Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE, 0)
                != Settings.Secure.LOCATION_MODE_OFF;
    }

    @Override
    public void showProgress(int message) {
        showStatus(getText(message), false);
        detail.setText("");
        start.setText(message == R.string.requesting_permission ? message : R.string.testing);
        start.setEnabled(false);
    }

    @Override
    public void showFailure(int message) {
        showStatus(getText(R.string.test_failed), false);
        detail.setText(message);
        allowRetry();
    }

    @Override
    public void showCode(String code, long elapsedMs) {
        showStatus(code, true);
        detail.setText(getString(R.string.check_code, elapsedMs));
        allowRetry();
    }

    private void showStatus(CharSequence text, boolean isCode) {
        status.setTextSize(isCode ? 36 : 21);
        status.setTypeface(isCode ? Typeface.MONOSPACE : Typeface.DEFAULT,
                isCode ? Typeface.BOLD : Typeface.NORMAL);
        status.setTextColor(getColor(isCode ? R.color.mint : R.color.primary_text));
        status.setText(text);
    }

    private void allowRetry() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        start.setText(R.string.retry);
        start.setEnabled(true);
    }
}
