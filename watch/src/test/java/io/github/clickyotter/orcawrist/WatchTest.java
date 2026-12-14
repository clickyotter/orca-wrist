package io.github.clickyotter.orcawrist;

import static android.Manifest.permission.BLUETOOTH_CONNECT;
import static android.Manifest.permission.BLUETOOTH_SCAN;
import static android.bluetooth.BluetoothGatt.GATT_SUCCESS;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.bluetooth.*;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;
import io.github.clickyotter.orcawrist.protocol.ExchangeSession;
import io.github.clickyotter.orcawrist.protocol.Probe;
import java.time.Duration;
import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContextImpl;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w240dp-h240dp-round-xhdpi")
public class WatchTest {
    private final BluetoothManager manager = mock(BluetoothManager.class);
    private final BluetoothAdapter adapter = mock(BluetoothAdapter.class);
    private final BluetoothLeScanner scanner = mock(BluetoothLeScanner.class);
    private final BluetoothDevice phone = mock(BluetoothDevice.class);
    private final BluetoothGatt gatt = mock(BluetoothGatt.class);
    private final BluetoothGattCharacteristic exchange = new BluetoothGattCharacteristic(
            Probe.EXCHANGE, BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE, 0);
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private Button start;
    private TextView status, detail;

    @Before public void open() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(BLUETOOTH_SCAN, BLUETOOTH_CONNECT);
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
        ShadowContextImpl base = org.robolectric.shadow.api.Shadow.extract(activity.getBaseContext());
        base.setSystemService(Context.BLUETOOTH_SERVICE, manager);
        when(manager.getAdapter()).thenReturn(adapter);
        when(adapter.isEnabled()).thenReturn(true);
        when(adapter.getBluetoothLeScanner()).thenReturn(scanner);
        start = activity.findViewById(R.id.start);
        status = activity.findViewById(R.id.status);
        detail = activity.findViewById(R.id.detail);
    }

    @After public void close() { controller.close(); }

    private ScanCallback scan() {
        start.performClick();
        assertFalse(start.isEnabled());
        ArgumentCaptor<ScanCallback> callback = ArgumentCaptor.forClass(ScanCallback.class);
        verify(scanner).startScan(anyList(), any(), callback.capture());
        return callback.getValue();
    }

    private BluetoothGattCallback connect() {
        ScanCallback scan = scan();
        when(phone.connectGatt(eq(activity), eq(false), any(), anyInt(), anyInt(), any())).thenReturn(gatt);
        ScanResult result = mock(ScanResult.class);
        when(result.getDevice()).thenReturn(phone);
        scan.onScanResult(1, result);
        shadowOf(Looper.getMainLooper()).idle();
        verify(scanner).stopScan(scan);
        ArgumentCaptor<BluetoothGattCallback> cb = ArgumentCaptor.forClass(BluetoothGattCallback.class);
        verify(phone).connectGatt(eq(activity), eq(false), cb.capture(), anyInt(), anyInt(), any());
        return cb.getValue();
    }

    private byte[] write(BluetoothGattCallback cb) {
        BluetoothGattService service = new BluetoothGattService(Probe.SERVICE, 0);
        service.addCharacteristic(exchange);
        when(gatt.discoverServices()).thenReturn(true);
        when(gatt.getService(Probe.SERVICE)).thenReturn(service);
        when(gatt.readCharacteristic(exchange)).thenReturn(true);
        cb.onConnectionStateChange(gatt, GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        cb.onServicesDiscovered(gatt, GATT_SUCCESS);
        ArgumentCaptor<byte[]> packet = ArgumentCaptor.forClass(byte[].class);
        verify(gatt).writeCharacteristic(eq(exchange), packet.capture(), eq(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT));
        cb.onCharacteristicWrite(gatt, exchange, GATT_SUCCESS);
        verify(gatt).readCharacteristic(exchange);
        return packet.getValue();
    }

    @Test public void watchButtonToPhoneSessionAndBackWithDuplicateRead() {
        BluetoothGattCallback cb = connect();
        byte[] request = write(cb);
        ExchangeSession session = new ExchangeSession(() -> 42);
        session.write(false, true, 0, request, (result, bytes) -> result == ExchangeSession.Status.SUCCESS);
        ExchangeSession.Responder read = (result, bytes) -> {
            assertEquals(ExchangeSession.Status.SUCCESS, result);
            cb.onCharacteristicRead(gatt, exchange, bytes, GATT_SUCCESS);
            return true;
        };
        assertEquals(Integer.valueOf(42), session.read(0, read));
        assertNull(session.read(0, read));
        assertEquals("000042", status.getText().toString());
        assertTrue(start.isEnabled());
        verify(gatt).disconnect();
        verify(gatt).close();
    }

    @Test public void staleResponseNeverShowsCode() {
        BluetoothGattCallback cb = connect();
        write(cb);
        cb.onCharacteristicRead(gatt, exchange, Probe.reply(Probe.request(), 42), GATT_SUCCESS);
        assertEquals(activity.getString(R.string.invalid_response), detail.getText());
        verify(gatt).close();
    }

    @Test @Config(sdk = 30) @SuppressWarnings("deprecation")
    public void legacyAndroidReadsCharacteristicValueAfterLocationGrant() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION);
        shadowOf(activity.getSystemService(android.location.LocationManager.class)).setLocationEnabled(true);
        BluetoothGattCallback cb = connect();
        BluetoothGattService service = new BluetoothGattService(Probe.SERVICE, 0);
        service.addCharacteristic(exchange);
        when(gatt.discoverServices()).thenReturn(true);
        when(gatt.getService(Probe.SERVICE)).thenReturn(service);
        when(gatt.writeCharacteristic(exchange)).thenReturn(true);
        when(gatt.readCharacteristic(exchange)).thenReturn(true);
        cb.onConnectionStateChange(gatt, GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        cb.onServicesDiscovered(gatt, GATT_SUCCESS);
        verify(gatt).writeCharacteristic(exchange);
        cb.onCharacteristicWrite(gatt, exchange, GATT_SUCCESS);
        exchange.setValue(Probe.reply(exchange.getValue(), 1234));
        cb.onCharacteristicRead(gatt, exchange, GATT_SUCCESS);
        assertEquals("001234", status.getText().toString());
        verify(gatt).close();
    }

    @Test public void leavingScreenCancelsScan() {
        ScanCallback callback = scan();
        controller.pause().stop();
        verify(scanner).stopScan(callback);
        assertEquals(activity.getString(R.string.cancelled), detail.getText());
    }

    @Test public void discoveryFailureClosesConnection() {
        BluetoothGattCallback callback = connect();
        when(gatt.discoverServices()).thenReturn(true);
        callback.onConnectionStateChange(gatt, GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        callback.onServicesDiscovered(gatt, GATT_SUCCESS);
        assertEquals(activity.getString(R.string.discovery_failed), detail.getText());
        verify(gatt).close();
    }

    @Test public void scanPermissionRaceDoesNotStrandStartButton() {
        doThrow(new SecurityException()).when(scanner).startScan(anyList(), any(), any(ScanCallback.class));
        start.performClick();
        assertEquals(activity.getString(R.string.nearby_permission_required), detail.getText());
        assertTrue(start.isEnabled());
    }

    @Test public void timeoutRejectsLateScanAndAllowsRetry() {
        ScanCallback callback = scan();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20));
        callback.onScanResult(1, mock(ScanResult.class));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(activity.getString(R.string.timed_out), detail.getText());
        assertTrue(start.isEnabled());
        verify(scanner).stopScan(callback);
    }

    @Test public void radioShutdownAndDuplicateDisconnectOnlyFinishOnce() {
        BluetoothGattCallback callback = connect();
        activity.sendBroadcast(new Intent(BluetoothAdapter.ACTION_STATE_CHANGED)
                .putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF));
        shadowOf(Looper.getMainLooper()).idle();
        callback.onConnectionStateChange(gatt, 1, BluetoothProfile.STATE_DISCONNECTED);
        assertEquals(activity.getString(R.string.bluetooth_off), detail.getText());
        verify(gatt).close();
    }

    @Test public void deniedPermissionAndDisabledRadioKeepRetryAvailable() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).denyPermissions(BLUETOOTH_SCAN);
        start.performClick();
        activity.onRequestPermissionsResult(1, new String[]{BLUETOOTH_SCAN}, new int[]{-1});
        assertEquals(activity.getString(R.string.nearby_permission_required), detail.getText());
        shadowOf(app).grantPermissions(BLUETOOTH_SCAN);
        when(adapter.isEnabled()).thenReturn(false);
        start.performClick();
        assertEquals(activity.getString(R.string.bluetooth_off), detail.getText());
        assertTrue(start.isEnabled());
        verifyNoInteractions(scanner);
    }
}
