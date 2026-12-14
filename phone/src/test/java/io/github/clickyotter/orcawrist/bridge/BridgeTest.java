package io.github.clickyotter.orcawrist.bridge;

import static android.Manifest.permission.*;
import static android.bluetooth.BluetoothGatt.GATT_SUCCESS;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.bluetooth.*;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;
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
@Config(sdk = 35)
public class BridgeTest {
    private final BluetoothManager manager = mock(BluetoothManager.class);
    private final BluetoothAdapter adapter = mock(BluetoothAdapter.class);
    private final BluetoothLeAdvertiser advertiser = mock(BluetoothLeAdvertiser.class);
    private final BluetoothGattServer server = mock(BluetoothGattServer.class);
    private final BluetoothDevice watch = mock(BluetoothDevice.class);
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private BridgeService service;
    private Button toggle;
    private BluetoothGattServerCallback callback;
    private BluetoothGattCharacteristic exchange;
    private AdvertiseCallback advertising;

    @Before public void open() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(BLUETOOTH_ADVERTISE, BLUETOOTH_CONNECT, POST_NOTIFICATIONS);
        BridgeStatus.set(R.string.status_stopped, false);
        BridgeStatus.count = 0;
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
        toggle = activity.findViewById(R.id.toggle);
        service = Robolectric.buildService(BridgeService.class).create().get();
        ShadowContextImpl base = org.robolectric.shadow.api.Shadow.extract(service.getBaseContext());
        base.setSystemService(Context.BLUETOOTH_SERVICE, manager);
        when(manager.getAdapter()).thenReturn(adapter);
        when(adapter.isEnabled()).thenReturn(true);
        when(adapter.getBluetoothLeAdvertiser()).thenReturn(advertiser);
        when(manager.openGattServer(eq(service), any())).thenReturn(server);
        when(server.addService(any())).thenReturn(true);
        when(server.sendResponse(any(), anyInt(), anyInt(), anyInt(), any())).thenReturn(true);
    }

    @After public void close() {
        service.onDestroy();
        controller.close();
    }

    private void pressToggle(String action) {
        toggle.performClick();
        Intent intent = shadowOf(activity).getNextStartedService();
        assertEquals(action, intent.getAction());
        service.onStartCommand(intent, 0, 1);
    }

    private void start() {
        pressToggle(BridgeService.ACTION_START);
        assertEquals(R.string.status_starting, BridgeStatus.message);
        ArgumentCaptor<BluetoothGattServerCallback> callbacks = ArgumentCaptor.forClass(BluetoothGattServerCallback.class);
        verify(manager).openGattServer(eq(service), callbacks.capture());
        callback = callbacks.getValue();
        ArgumentCaptor<BluetoothGattService> added = ArgumentCaptor.forClass(BluetoothGattService.class);
        verify(server).addService(added.capture());
        assertEquals(Probe.SERVICE, added.getValue().getUuid());
        exchange = added.getValue().getCharacteristic(Probe.EXCHANGE);
        callback.onServiceAdded(GATT_SUCCESS, added.getValue());
        shadowOf(Looper.getMainLooper()).idle();
        ArgumentCaptor<AdvertiseCallback> cb = ArgumentCaptor.forClass(AdvertiseCallback.class);
        verify(advertiser).startAdvertising(any(), any(), cb.capture());
        advertising = cb.getValue();
        advertising.onStartSuccess(null);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(R.string.status_ready, BridgeStatus.message);
    }

    @Test public void backgroundRoundTripThenStopIgnoresLateCallbacks() {
        start();
        controller.pause().stop();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(30));
        byte[] request = Probe.request();
        callback.onConnectionStateChange(watch, GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        callback.onCharacteristicWriteRequest(watch, 1, exchange, false, true, 0, request);
        callback.onCharacteristicReadRequest(watch, 2, 0, exchange);
        shadowOf(Looper.getMainLooper()).idle();
        verify(server).sendResponse(watch, 1, GATT_SUCCESS, 0, null);
        ArgumentCaptor<byte[]> response = ArgumentCaptor.forClass(byte[].class);
        verify(server).sendResponse(eq(watch), eq(2), eq(GATT_SUCCESS), eq(0), response.capture());
        int code = Probe.readCode(request, response.getValue());
        assertEquals(1, BridgeStatus.count);
        controller.restart().start().resume();
        assertEquals(Probe.format(code), ((TextView) activity.findViewById(R.id.code)).getText());
        pressToggle(BridgeService.ACTION_STOP);
        verify(advertiser).stopAdvertising(advertising);
        verify(server).close();
        advertising.onStartSuccess(null);
        callback.onCharacteristicReadRequest(watch, 3, 0, exchange);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(BridgeStatus.active);
        assertEquals(R.string.status_stopped, BridgeStatus.message);
        verify(server, never()).sendResponse(eq(watch), eq(3), anyInt(), anyInt(), any());
    }

    @Test public void disconnectedWatchCannotReadPreviousReply() {
        start();
        callback.onConnectionStateChange(watch, GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        callback.onCharacteristicWriteRequest(watch, 1, exchange, false, true, 0, Probe.request());
        callback.onConnectionStateChange(watch, GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED);
        callback.onConnectionStateChange(watch, GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        callback.onCharacteristicReadRequest(watch, 2, 0, exchange);
        shadowOf(Looper.getMainLooper()).idle();
        verify(server).sendResponse(watch, 2, BluetoothGatt.GATT_READ_NOT_PERMITTED, 0, null);
        assertEquals(0, BridgeStatus.count);
    }

    @Test public void timeoutClosesServerBeforeAdvertising() {
        pressToggle(BridgeService.ACTION_START);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10));
        assertEquals(R.string.status_timeout, BridgeStatus.message);
        verify(server).close();
        verifyNoInteractions(advertiser);
    }

    @Test public void restartClearsOldComparisonCode() {
        BridgeStatus.answered(42);
        pressToggle(BridgeService.ACTION_START);
        assertEquals(0, BridgeStatus.count);
        assertEquals(activity.getString(R.string.no_code),
                ((TextView) activity.findViewById(R.id.code)).getText());
    }

    @Test public void notificationDenialStillAllowsUserInitiatedTest() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(POST_NOTIFICATIONS);
        toggle.performClick();
        assertNull(shadowOf(activity).getNextStartedService());
        activity.onRequestPermissionsResult(2, new String[]{POST_NOTIFICATIONS}, new int[]{-1});
        assertEquals(BridgeService.ACTION_START, shadowOf(activity).getNextStartedService().getAction());
    }

    @Test public void failedServiceRegistrationDoesNotAdvertise() {
        when(server.addService(any())).thenReturn(false);
        pressToggle(BridgeService.ACTION_START);
        assertEquals(R.string.status_failed, BridgeStatus.message);
        verify(server).close();
        verifyNoInteractions(advertiser);
    }

    @Test public void permissionRaceAtStartupCanRetry() {
        when(manager.openGattServer(eq(service), any())).thenThrow(new SecurityException());
        pressToggle(BridgeService.ACTION_START);
        assertFalse(BridgeStatus.active);
        assertEquals(activity.getString(R.string.start), toggle.getText());
        verifyNoInteractions(advertiser);
    }

    @Test public void unavailableRadioStopsAndPermissionDenialDoesNotStart() {
        when(adapter.isEnabled()).thenReturn(false);
        pressToggle(BridgeService.ACTION_START);
        assertEquals(R.string.status_bluetooth_off, BridgeStatus.message);
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(BLUETOOTH_CONNECT);
        toggle.performClick();
        activity.onRequestPermissionsResult(1, new String[]{BLUETOOTH_CONNECT}, new int[]{-1});
        assertNull(shadowOf(activity).getNextStartedService());
        assertEquals(R.string.status_permission, BridgeStatus.message);
        assertFalse(BridgeStatus.active);
    }

    @Test public void revokeDuringAdvertisingStopsService() {
        start();
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(BLUETOOTH_ADVERTISE);
        service.sendBroadcast(new Intent(BluetoothAdapter.ACTION_STATE_CHANGED));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(R.string.status_permission, BridgeStatus.message);
        verify(server).close();
    }
}
