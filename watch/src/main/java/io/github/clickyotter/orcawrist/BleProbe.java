package io.github.clickyotter.orcawrist;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;

import java.util.Collections;

import io.github.clickyotter.orcawrist.protocol.Probe;

import static io.github.clickyotter.orcawrist.ProbeRound.Phase.CONNECTING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.DISCOVERING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.READING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.SCANNING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.WRITING;

// MainActivity checks permissions before start; guarded BLE calls handle revocation races.
@SuppressLint("MissingPermission")
final class BleProbe {
    interface Listener {
        void showProgress(int message);
        void showFailure(int message);
        void showCode(String code, long elapsedMs);
    }

    private static final long TIMEOUT_MS = 20_000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Listener listener;
    private Round active;

    BleProbe(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    boolean isRunning() {
        return active != null;
    }

    void start() {
        if (isRunning()) {
            return;
        }
        active = new Round();
        active.start();
    }

    void cancel() {
        if (active != null) {
            active.fail(R.string.cancelled);
        }
    }

    void bluetoothOff() {
        if (active != null) {
            active.fail(R.string.bluetooth_off);
        }
    }

    private final class Round {
        private final ProbeRound state = new ProbeRound(SystemClock.elapsedRealtime(), TIMEOUT_MS);
        private final byte[] request = Probe.request();
        private final Runnable timeout = () -> fail(R.string.timed_out);
        private BluetoothLeScanner scanner;
        private BluetoothGatt gatt;

        private final ScanCallback scanCallback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> runIfActive(() -> connect(result.getDevice())));
            }

            @Override
            public void onScanFailed(int errorCode) {
                main.post(() -> runIfActive(() -> {
                    if (state.phase() == SCANNING) {
                        fail(R.string.scan_failed);
                    }
                }));
            }
        };

        private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt connection, int status, int newState) {
                runIfActive(() -> {
                    if (status != BluetoothGatt.GATT_SUCCESS
                            || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        fail(R.string.connection_failed);
                    } else if (newState == BluetoothProfile.STATE_CONNECTED && advance(CONNECTING)
                            && !connection.discoverServices()) {
                        fail(R.string.discovery_failed);
                    }
                });
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt connection, int status) {
                runIfActive(() -> {
                    if (!advance(DISCOVERING)) {
                        return;
                    }
                    BluetoothGattService service = status == BluetoothGatt.GATT_SUCCESS
                            ? connection.getService(Probe.SERVICE) : null;
                    BluetoothGattCharacteristic exchange = service == null
                            ? null : service.getCharacteristic(Probe.EXCHANGE);
                    int required = BluetoothGattCharacteristic.PROPERTY_READ
                            | BluetoothGattCharacteristic.PROPERTY_WRITE;
                    if (exchange == null || (exchange.getProperties() & required) != required) {
                        fail(R.string.discovery_failed);
                        return;
                    }
                    listener.showProgress(R.string.exchanging);
                    if (!writeRequest(connection, exchange)) {
                        fail(R.string.write_failed);
                    }
                });
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt connection,
                    BluetoothGattCharacteristic characteristic, int status) {
                runIfActive(() -> {
                    if (Probe.EXCHANGE.equals(characteristic.getUuid()) && advance(WRITING)
                            && (status != BluetoothGatt.GATT_SUCCESS
                            || !connection.readCharacteristic(characteristic))) {
                        fail(status == BluetoothGatt.GATT_SUCCESS
                                ? R.string.read_failed : R.string.write_failed);
                    }
                });
            }

            @Override
            public void onCharacteristicRead(BluetoothGatt connection,
                    BluetoothGattCharacteristic characteristic, byte[] value, int status) {
                handleRead(characteristic, value, status);
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onCharacteristicRead(BluetoothGatt connection,
                    BluetoothGattCharacteristic characteristic, int status) {
                if (Build.VERSION.SDK_INT < 33) {
                    handleRead(characteristic, characteristic.getValue(), status);
                }
            }
        };

        private void start() {
            runIfActive(() -> {
                BluetoothManager manager = context.getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                if (adapter == null) {
                    fail(R.string.bluetooth_unavailable);
                    return;
                }
                if (!adapter.isEnabled()) {
                    fail(R.string.bluetooth_off);
                    return;
                }
                scanner = adapter.getBluetoothLeScanner();
                if (scanner == null) {
                    fail(R.string.bluetooth_unavailable);
                    return;
                }
                listener.showProgress(R.string.scanning);
                main.postDelayed(timeout, TIMEOUT_MS);
                ScanFilter filter = new ScanFilter.Builder()
                        .setServiceUuid(new ParcelUuid(Probe.SERVICE)).build();
                ScanSettings settings = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
                scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
            });
        }

        private void connect(BluetoothDevice device) {
            if (!advance(SCANNING)) {
                return;
            }
            stopScan();
            listener.showProgress(R.string.connecting);
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M_MASK, main);
            if (gatt == null) {
                fail(R.string.connection_failed);
            }
        }

        @SuppressWarnings("deprecation")
        private boolean writeRequest(BluetoothGatt connection, BluetoothGattCharacteristic exchange) {
            int writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            if (Build.VERSION.SDK_INT >= 33) {
                return connection.writeCharacteristic(exchange, request, writeType)
                        == BluetoothStatusCodes.SUCCESS;
            }
            exchange.setWriteType(writeType);
            return exchange.setValue(request) && connection.writeCharacteristic(exchange);
        }

        private void handleRead(BluetoothGattCharacteristic exchange, byte[] response, int status) {
            runIfActive(() -> {
                long now = SystemClock.elapsedRealtime();
                if (!Probe.EXCHANGE.equals(exchange.getUuid()) || !state.advance(READING, now)) {
                    return;
                }
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail(R.string.read_failed);
                    return;
                }
                String code;
                try {
                    code = Probe.format(Probe.readCode(request, response));
                } catch (IllegalArgumentException invalidResponse) {
                    fail(R.string.invalid_response);
                    return;
                }
                finish();
                listener.showCode(code, state.elapsed(now));
            });
        }

        private boolean advance(ProbeRound.Phase expected) {
            return state.advance(expected, SystemClock.elapsedRealtime());
        }

        private void runIfActive(Runnable operation) {
            if (active != this) {
                return;
            }
            if (state.expired(SystemClock.elapsedRealtime())) {
                fail(R.string.timed_out);
                return;
            }
            try {
                operation.run();
            } catch (SecurityException revoked) {
                fail(MainActivity.permissionError());
            } catch (IllegalStateException radioUnavailable) {
                fail(R.string.bluetooth_unavailable);
            }
        }

        private void fail(int message) {
            finish();
            listener.showFailure(message);
        }

        private void finish() {
            active = null;
            state.finish();
            main.removeCallbacks(timeout);
            stopScan();
            if (gatt != null) {
                try {
                    try {
                        gatt.disconnect();
                    } finally {
                        gatt.close();
                    }
                } catch (SecurityException | IllegalStateException radioUnavailable) {
                    // Revocation or radio shutdown can race cleanup.
                }
                gatt = null;
            }
        }

        private void stopScan() {
            if (scanner != null) {
                try {
                    scanner.stopScan(scanCallback);
                } catch (SecurityException | IllegalStateException radioUnavailable) {
                    // Revocation or radio shutdown can race cleanup.
                }
                scanner = null;
            }
        }
    }
}
