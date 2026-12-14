package io.github.clickyotter.orcawrist.bridge;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import io.github.clickyotter.orcawrist.protocol.ExchangeSession;
import io.github.clickyotter.orcawrist.protocol.Probe;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

public final class BridgeService extends Service {
    static final String ACTION_START = "io.github.clickyotter.orcawrist.bridge.START";
    static final String ACTION_STOP = "io.github.clickyotter.orcawrist.bridge.STOP";
    private static final String CHANNEL = "bridge_test";
    private static final int NOTIFICATION_ID = 1;
    private static final long START_TIMEOUT_MS = 10_000;
    private static final int ATT_INSUFFICIENT_RESOURCES = 0x11;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    private Run run;

    static boolean hasBluetoothPermissions(Context context) {
        return Build.VERSION.SDK_INT < 31
                || (context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                        == PackageManager.PERMISSION_GRANTED
                    && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                        == PackageManager.PERMISSION_GRANTED);
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            finish(R.string.status_stopped);
        } else if (ACTION_START.equals(action) && run == null) {
            startTest();
        } else if (run == null) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (run != null) {
            release();
            BridgeStatus.set(R.string.status_stopped, false);
        }
        super.onDestroy();
    }

    private void startTest() {
        if (!hasBluetoothPermissions(this)) {
            finish(R.string.status_permission);
            return;
        }
        try {
            startForeground(NOTIFICATION_ID, notification());
            BridgeStatus.set(R.string.status_starting, true);
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) {
                finish(R.string.status_unsupported);
                return;
            }
            if (!adapter.isEnabled()) {
                finish(R.string.status_bluetooth_off);
                return;
            }
            BluetoothLeAdvertiser advertiser = adapter.getBluetoothLeAdvertiser();
            if (advertiser == null) {
                finish(R.string.status_unsupported);
                return;
            }

            Run current = new Run(adapter, advertiser);
            run = current;
            IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(current.bluetoothChanges, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(current.bluetoothChanges, filter);
            }
            current.receiverRegistered = true;
            if (!adapter.isEnabled()) {
                finish(R.string.status_bluetooth_off);
                return;
            }

            current.server = manager.openGattServer(this, current.gattCallbacks);
            BluetoothGattService service = new BluetoothGattService(Probe.SERVICE,
                    BluetoothGattService.SERVICE_TYPE_PRIMARY);
            service.addCharacteristic(current.exchange);
            if (current.server == null || !current.server.addService(service)) {
                finish(R.string.status_failed);
                return;
            }
            main.postDelayed(current.timeout, START_TIMEOUT_MS);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException failure) {
            fail(failure);
        }
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, BridgeService.class).setAction(ACTION_STOP), flags);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_bridge)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.notification_text))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop), stop)
                        .build())
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .build();
    }

    private void fail(RuntimeException failure) {
        finish(failure instanceof SecurityException && !hasBluetoothPermissions(this)
                ? R.string.status_permission : R.string.status_failed);
    }

    private void finish(int status) {
        release();
        BridgeStatus.set(status, false);
        stopSelf();
    }

    private void release() {
        Run previous = run;
        run = null;
        if (previous != null) {
            main.removeCallbacks(previous.timeout);
            if (previous.receiverRegistered) unregisterReceiver(previous.bluetoothChanges);
            previous.sessions.clear();
            // Permission or adapter loss can block one cleanup call while the others still work.
            if (previous.advertisingRequested) {
                try {
                    previous.advertiser.stopAdvertising(previous.advertiseCallbacks);
                } catch (SecurityException | IllegalStateException ignored) {}
            }
            if (previous.server != null) {
                try {
                    previous.server.close();
                } catch (SecurityException | IllegalStateException ignored) {}
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    private static int gattStatus(ExchangeSession.Status status) {
        return switch (status) {
            case SUCCESS -> BluetoothGatt.GATT_SUCCESS;
            case INVALID_OFFSET -> BluetoothGatt.GATT_INVALID_OFFSET;
            case NOT_SUPPORTED, INVALID_REQUEST -> BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
            case NOT_READY -> BluetoothGatt.GATT_READ_NOT_PERMITTED;
            case FULL -> ATT_INSUFFICIENT_RESOURCES;
        };
    }

    private final class Run {
        final BluetoothAdapter adapter;
        final BluetoothLeAdvertiser advertiser;
        final Map<BluetoothDevice, ExchangeSession> sessions = new HashMap<>();
        final BluetoothGattCharacteristic exchange = new BluetoothGattCharacteristic(Probe.EXCHANGE,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE);
        BluetoothGattServer server;
        boolean receiverRegistered;
        boolean advertisingRequested;

        Run(BluetoothAdapter adapter, BluetoothLeAdvertiser advertiser) {
            this.adapter = adapter;
            this.advertiser = advertiser;
        }

        final Runnable timeout = () -> {
            if (run == this) finish(R.string.status_timeout);
        };

        final BroadcastReceiver bluetoothChanges = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                    dispatch(Run.this::checkBluetooth);
                }
            }
        };

        final AdvertiseCallback advertiseCallbacks = new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settings) {
                dispatch(() -> {
                    if (checkBluetooth()) {
                        main.removeCallbacks(timeout);
                        BridgeStatus.set(R.string.status_ready, true);
                    }
                });
            }

            @Override public void onStartFailure(int errorCode) {
                dispatch(() -> {
                    if (checkBluetooth()) finish(R.string.status_failed);
                });
            }
        };

        final BluetoothGattServerCallback gattCallbacks = new BluetoothGattServerCallback() {
            @Override public void onServiceAdded(int status, BluetoothGattService service) {
                dispatch(() -> {
                    if (!Probe.SERVICE.equals(service.getUuid()) || advertisingRequested) return;
                    if (!checkBluetooth()) return;
                    if (status == BluetoothGatt.GATT_SUCCESS) advertise();
                    else finish(R.string.status_failed);
                });
            }

            @Override public void onConnectionStateChange(BluetoothDevice device, int status,
                                                          int newState) {
                dispatch(() -> {
                    if (status != BluetoothGatt.GATT_SUCCESS
                            || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        sessions.remove(device);
                    } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                        sessions.computeIfAbsent(device, ignored -> new ExchangeSession(
                                () -> random.nextInt(1_000_000)));
                    }
                });
            }

            @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                    BluetoothGattCharacteristic characteristic, boolean preparedWrite,
                    boolean responseNeeded, int offset, byte[] value) {
                byte[] request = value == null ? null : value.clone();
                dispatch(() -> {
                    ExchangeSession session = session(device, characteristic);
                    if (session != null) {
                        session.write(preparedWrite, responseNeeded, offset, request,
                                (status, reply) -> respond(device, requestId, offset, status, reply));
                    } else if (responseNeeded) {
                        respond(device, requestId, offset, ExchangeSession.Status.NOT_SUPPORTED, null);
                    }
                });
            }

            @Override public void onCharacteristicReadRequest(BluetoothDevice device, int requestId,
                    int offset, BluetoothGattCharacteristic characteristic) {
                dispatch(() -> {
                    ExchangeSession session = session(device, characteristic);
                    if (session == null) {
                        respond(device, requestId, offset, ExchangeSession.Status.NOT_SUPPORTED, null);
                        return;
                    }
                    Integer code = session.read(offset,
                            (status, reply) -> respond(device, requestId, offset, status, reply));
                    if (code != null) BridgeStatus.answered(code);
                });
            }

            @Override public void onExecuteWrite(BluetoothDevice device, int requestId,
                                                  boolean execute) {
                dispatch(() -> respond(device, requestId, 0, ExchangeSession.Status.NOT_SUPPORTED,
                        null));
            }
        };

        boolean checkBluetooth() {
            if (!hasBluetoothPermissions(BridgeService.this)) {
                finish(R.string.status_permission);
            } else if (!adapter.isEnabled()) {
                finish(R.string.status_bluetooth_off);
            } else {
                return true;
            }
            return false;
        }

        void advertise() throws SecurityException {
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setConnectable(true)
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                    .build();
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(Probe.SERVICE))
                    .build();
            advertisingRequested = true;
            advertiser.startAdvertising(settings, data, advertiseCallbacks);
        }

        ExchangeSession session(BluetoothDevice device, BluetoothGattCharacteristic characteristic) {
            return Probe.EXCHANGE.equals(characteristic.getUuid()) ? sessions.get(device) : null;
        }

        boolean respond(BluetoothDevice device, int requestId, int offset,
                        ExchangeSession.Status status, byte[] value) throws SecurityException {
            return server.sendResponse(device, requestId, gattStatus(status), offset, value);
        }

        void dispatch(Runnable callback) {
            main.post(() -> {
                if (run != this) return;
                try {
                    callback.run();
                } catch (RuntimeException failure) {
                    fail(failure);
                }
            });
        }
    }
}
