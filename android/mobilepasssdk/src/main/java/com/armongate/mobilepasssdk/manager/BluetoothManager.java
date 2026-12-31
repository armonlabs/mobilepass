package com.armongate.mobilepasssdk.manager;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Base64;

import com.armongate.mobilepasssdk.constant.DataTypes;
import com.armongate.mobilepasssdk.constant.LogCodes;
import com.armongate.mobilepasssdk.constant.PacketHeaders;
import com.armongate.mobilepasssdk.constant.SdkInfo;
import com.armongate.mobilepasssdk.constant.UUIDs;
import com.armongate.mobilepasssdk.delegate.BluetoothManagerDelegate;
import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.flow.CredentialValidator;
import com.armongate.mobilepasssdk.model.BLEDataContent;
import com.armongate.mobilepasssdk.model.BLEScanConfiguration;
import com.armongate.mobilepasssdk.model.DeviceCapability;
import com.armongate.mobilepasssdk.model.DeviceConnection;
import com.armongate.mobilepasssdk.model.DeviceConnectionInfo;
import com.armongate.mobilepasssdk.model.DeviceConnectionStatus;
import com.armongate.mobilepasssdk.model.DeviceInRange;
import com.armongate.mobilepasssdk.model.DeviceWriteItem;
import com.armongate.mobilepasssdk.protocol.LegacyChallengeResponse;
import com.armongate.mobilepasssdk.protocol.MacBleMessage;
import com.armongate.mobilepasssdk.protocol.MacBleTransfer;
import com.armongate.mobilepasssdk.service.MacRequest;
import com.armongate.mobilepasssdk.util.ConverterUtil;
import com.armongate.mobilepasssdk.util.DataParserUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;

public class BluetoothManager {

    // Singleton

    private static BluetoothManager instance = null;
    private BluetoothManager() {
        String manufacturer = Build.MANUFACTURER;
        LogManager.getInstance().debug("Device manufacturer: " + manufacturer.toUpperCase());
    }

    public static BluetoothManager getInstance() {
        if (instance == null) {
            instance = new BluetoothManager();
        }

        return instance;
    }

    // Fields

    public BluetoothManagerDelegate delegate;

    private Context                         activeContext               = null;
    private DeviceCapability                bluetoothState              = null;

    private List<UUID>                      filterServiceUUIDs          = new ArrayList<>();
    private List<UUID>                      filterCharacteristicUUIDs   = new ArrayList<>();

    private Map<String, DeviceInRange>      currentDevicesInRange       = new HashMap<>();
    private Map<String, DeviceConnection>   currentConnectedDevices     = new HashMap<>();
    private BLEScanConfiguration            currentConfiguration        = null;
    private BluetoothAdapter                currentBluetoothAdapter     = null;
    private BluetoothLeScanner              currentBluetoothScanner     = null;

    private boolean                         isConnectionActive          = false;
    private Map<String, Long>               lastConnectionTime          = new HashMap<>();

    private boolean                         isScanningActive            = false;
    private boolean                         isReceiverRegistered        = false;
    
    private final Queue<DeviceWriteItem>    mWriteQueue     = new LinkedList<>();
    private boolean                         mWriteActive    = false;
    private int                             mReconnectCount = 0;
    private boolean                         shouldAllowReconnect = true; // Prevent reconnect after manual disconnect

    /** Limit of the protocol, counted from the start message */
    private static final long               MAC_TRANSFER_TIMEOUT_MS = 10000;
    /** The device waits up to 20 seconds for the decision of Mac+ */
    private static final long               MAC_RESULT_TIMEOUT_MS   = 22000;
    private static final Object             MAC_TIMER_TOKEN         = new Object();
    private static final int                DEFAULT_MTU             = 23;

    private final Handler                   mainHandler     = new Handler(Looper.getMainLooper());
    private MacSession                      macSession      = null;
    private int                             currentMtu      = DEFAULT_MTU;

    // Public Functions

    public void setContext(Context context) {
        this.activeContext = context;

        if (this.currentBluetoothAdapter == null) {
            readyBluetoothAdapter();
        }
    }

    private boolean needsBluetoothPermission() {
        return missingScanPermission() || missingConnectPermission();
    }

    private boolean missingScanPermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && this.activeContext != null
                && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED;
    }

    private boolean missingConnectPermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && this.activeContext != null
                && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED;
    }

    private boolean needsLocationPermission() {
        // Location permission is required for BLE scanning on Android 11 (API 30) and below
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && this.activeContext != null) {
            boolean hasFineLocation = this.activeContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            boolean hasCoarseLocation = this.activeContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            return !hasFineLocation && !hasCoarseLocation;
        }
        return false;
    }

    public DeviceCapability getCurrentState() {
        if (this.bluetoothState == null) {
            this.bluetoothState = new DeviceCapability(false, false, needsBluetoothPermission());
        } else {
            this.bluetoothState.needAuthorize = needsBluetoothPermission() || needsLocationPermission();
        }

        return this.bluetoothState;
    }

    public void registerStateReceiver() {
        if (this.currentBluetoothScanner != null && this.activeContext != null && !this.isReceiverRegistered) {
            this.registerReceiver();
        }
    }

    public void unregisterStateReceiver() {
        if (this.currentBluetoothScanner != null && this.activeContext != null && this.isReceiverRegistered) {
            this.activeContext.unregisterReceiver(mBLEStateReceiver);

            LogManager.getInstance().info("Bluetooth state listener is unregistered");
            this.isReceiverRegistered = false;
        }
    }

    public void setReady() {
        if (currentBluetoothAdapter == null) {
            readyBluetoothAdapter();
        }
    }

    public void startScan(BLEScanConfiguration configuration) {
        LogManager.getInstance().info("Bluetooth scanner is starting...");

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in startScan. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        // Check current Bluetooth Adapter instance
        setReady();

        // Check current Bluetooth Scanner instance
        if (currentBluetoothScanner == null) {
            if (currentBluetoothAdapter != null) {
                currentBluetoothScanner = currentBluetoothAdapter.getBluetoothLeScanner();

                if (currentBluetoothScanner == null) {
                    LogManager.getInstance().error("Bluetooth scanner has been received as null from adapter, so starting scan has been ignored", LogCodes.BLUETOOTH_SCANNER_FAILED);
                    return;
                }
            } else {
                LogManager.getInstance().warn("Bluetooth adapter has not been initialized, so starting scan has been ignored", LogCodes.BLUETOOTH_SCANNING_FLOW);
                return;
            }

            LogManager.getInstance().info("Bluetooth scanner has been initialized");
        } else {
            LogManager.getInstance().info("Bluetooth scanner has already been initialized");
        }

        LogManager.getInstance().debug("Flush pending scan results for Bluetooth scanner to ready for next scanning");
        currentBluetoothScanner.flushPendingScanResults(mPeripheralScanCallback);

        // Ready for new scanning
        clearFieldsForNewScan(configuration);

        // Prepare service and characteristic UUID lists for new scan
        List<ScanFilter>    scanFilters     = prepareUUIDLists();
        ScanSettings        scanSettings    = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();

        LogManager.getInstance().info("Bluetooth scanner is ready for scanning");

        // Check active scanning status
        if (isScanningActive) {
            LogManager.getInstance().info("Bluetooth scanner is already scanning, new session has been ignored!");
            return;
        }

        isScanningActive = true;

        LogManager.getInstance().info("Scanning nearby BLE devices now");
        currentBluetoothScanner.startScan(scanFilters, scanSettings, mPeripheralScanCallback);
    }

    public void stopScan(boolean disconnect) {
        LogManager.getInstance().info("Bluetooth scanner is stopping...");

        if (disconnect) {
            clearMacSession();
        }

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in stopScan. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        if(currentBluetoothAdapter == null || currentBluetoothScanner == null) {
            LogManager.getInstance().info("Bluetooth scanner has not been initialized yet, so stop request has been ignored");
            return;
        }

        isScanningActive = false;
        shouldAllowReconnect = false; // Prevent automatic reconnect after manual stop

        try {
            currentBluetoothScanner.stopScan(mPeripheralScanCallback);
            currentBluetoothScanner.flushPendingScanResults(mPeripheralScanCallback);

            LogManager.getInstance().info("Bluetooth scanner has been stopped successfully");
        } catch (Exception ex) {
            LogManager.getInstance().warn("Stop Bluetooth scanner request has been failed, error: " + ex.getLocalizedMessage(), LogCodes.BLUETOOTH_SCANNING_FLOW);
            LogManager.getInstance().warn("Bluetooth scanning may be in progress, but incoming results are not being processed.", LogCodes.BLUETOOTH_SCANNING_FLOW);
        }

        if (disconnect) {
            disconnect();
        }
    }

    public void connectToDevice(String deviceIdentifier) {
        LogManager.getInstance().debug("Connect to device is requested for identifier: " + deviceIdentifier);

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in connectToDevice. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        if(isConnectionActive) {
            LogManager.getInstance().warn("Another Bluetooth connection is active, so new one has been ignored", LogCodes.BLUETOOTH_CONNECTION_DUPLICATE);
            return;
        }

        DeviceInRange deviceInRange = currentDevicesInRange.get(deviceIdentifier);

        if (deviceInRange != null) {
            isConnectionActive = true;
            onConnectionStateChanged(deviceIdentifier, DeviceConnectionStatus.ConnectionState.CONNECTING);

            LogManager.getInstance().info("Connecting to device with service UUID: " + deviceInRange.serviceUUID);

            BluetoothGatt connection = deviceInRange.device.connectGatt(activeContext, false, mBluetoothGattCallback);
            currentConnectedDevices.put(deviceIdentifier, new DeviceConnection(deviceInRange.device, deviceInRange.serviceUUID, connection));
        } else {
            LogManager.getInstance().warn("Connecting to device has been ignored, because selected device has not been found in range now", LogCodes.BLUETOOTH_CONNECTION_NOT_FOUND);
            onConnectionStateChanged(deviceIdentifier, DeviceConnectionStatus.ConnectionState.NOT_FOUND);
        }
    }

    public void disconnectFromDevice() {
        disconnect();
    }

    // Private Functions

    private void readyBluetoothAdapter() {
        LogManager.getInstance().info("Bluetooth adapter is initializing...");

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in readyBluetoothAdapter. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        android.bluetooth.BluetoothManager manager = (android.bluetooth.BluetoothManager) this.activeContext.getSystemService(Context.BLUETOOTH_SERVICE);

        if (manager != null) {
            this.currentBluetoothAdapter = manager.getAdapter();

            if (this.currentBluetoothAdapter != null) {
                LogManager.getInstance().info("Bluetooth adapter is ready for scanner");
                this.registerReceiver();
            } else {
                LogManager.getInstance().error("Bluetooth adapter has been received as null from BluetoothManager instance of Android system", LogCodes.BLUETOOTH_ADAPTER_ERROR);
            }
        } else {
            LogManager.getInstance().error("Bluetooth adapter could not be accessed, because empty manager instance has been received from Android system", LogCodes.BLUETOOTH_ADAPTER_ERROR);
        }
    }

    private void registerReceiver() {
        if (this.currentBluetoothAdapter != null && this.activeContext != null) {
            this.updateBLECapability(this.currentBluetoothAdapter.getState());

            IntentFilter bleStateFilter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            this.activeContext.registerReceiver(mBLEStateReceiver, bleStateFilter);

            LogManager.getInstance().info("Bluetooth state listener has been registered");
            this.isReceiverRegistered = true;
        } else {
            LogManager.getInstance().debug("Register receiver has been cancelled because of empty adapter or context reference");
        }
    }

    private void updateBLECapability(int state) {
        LogManager.getInstance().info("Bluetooth state changed. Supported: " + (this.currentBluetoothAdapter != null) + ", State: " + (state == BluetoothAdapter.STATE_ON ? "Enabled" : "Disabled"));
        this.bluetoothState = new DeviceCapability(
                this.currentBluetoothAdapter != null,
                state == BluetoothAdapter.STATE_ON,
                needsBluetoothPermission()
        );

        if (delegate != null) {
            delegate.onBLEStateChanged(this.bluetoothState);
        }
    }

    private void clearFieldsForNewScan(BLEScanConfiguration configuration) {
        // Set fields for new scanning
        currentConfiguration = configuration;

        // Clear devices that found before
        currentDevicesInRange.clear();

        // Clear devices that stay in connected devices list
        currentConnectedDevices.clear();

        // Clear connection limit flags
        isConnectionActive = false;
        mWriteQueue.clear();
        mWriteActive = false;
        
        clearMacSession();

        // Reset reconnection flags for new scan
        mReconnectCount = 0;
        shouldAllowReconnect = true; // Allow reconnect for connection errors during active scan

        LogManager.getInstance().debug("Related fields are cleared for new scanning session");
    }

    private List<ScanFilter> prepareUUIDLists() {
        if (currentConfiguration == null) {
            return new ArrayList<>();
        }

        filterServiceUUIDs.clear();
        filterCharacteristicUUIDs.clear();

        for (String uuid :
                currentConfiguration.deviceList.keySet()) {
            LogManager.getInstance().debug("Filter services with uuid: " + uuid);
            try {
                filterServiceUUIDs.add(UUID.fromString(uuid));
            }  catch (IllegalArgumentException e) {
                LogManager.getInstance().error("Invalid UUID format for service: " + uuid, LogCodes.BLUETOOTH_SCANNING_FLOW);
            }

            try {
                filterCharacteristicUUIDs.add(UUID.fromString(UUIDs.CHARACTERISTIC));
            }  catch (IllegalArgumentException e) {
                LogManager.getInstance().error("Invalid UUID format for characteristic: " + UUIDs.CHARACTERISTIC, LogCodes.BLUETOOTH_SCANNING_FLOW);
            }
        }

        // Dynamic filtering is active for SDK, so ScanFilter builder has not been used
        return new ArrayList<>();
    }

    private void disconnect() {
        LogManager.getInstance().info("Disconnect from connected device is requested");

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in disconnect. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        boolean waitingDisconnect = false;

        if (currentConnectedDevices != null && currentConnectedDevices.size() > 0) {
            for (DeviceConnection connectedDevice :
                    currentConnectedDevices.values()) {
                if (connectedDevice.connection == null) {
                    LogManager.getInstance().info("Peripheral exists in connected devices list, but not connected now.");
                    break;
                }

                LogManager.getInstance().info("Disconnecting from peripheral");
                waitingDisconnect = true;
                connectedDevice.connection.disconnect();
            }
        }

        if (!waitingDisconnect) {
            LogManager.getInstance().info("There is no connected device now, disconnection flow is not required");
            onDisconnectedCompleted();
        }
    }

    private void onDisconnectedCompleted() {
        LogManager.getInstance().info("Disconnecting from device is completed");
        isConnectionActive = false;
        mReconnectCount = 0;
    }

    private void onConnectionStateChanged(String identifier, DeviceConnectionStatus.ConnectionState connectionState) {
        onConnectionStateChanged(identifier, connectionState, null, null, null);
    }

    private void onConnectionStateChanged(String identifier, DeviceConnectionStatus.ConnectionState connectionState, Integer failReason, String message, String resultCode) {
        LogManager.getInstance().info("Bluetooth connection state changed for " + (identifier != null ? identifier : "-") + " > " + connectionState.toString());

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in onConnectionStateChanged. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        // For FAILED state: disconnect BEFORE notifying delegate to prevent duplicate callbacks
        // The disconnect() will trigger GATT callbacks that could send another FAILED event
        boolean shouldDisconnect = (connectionState == DeviceConnectionStatus.ConnectionState.FAILED);
        
        if (shouldDisconnect) {
            LogManager.getInstance().warn("Bluetooth connection to device has failed - disconnecting before delegate callback", LogCodes.BLUETOOTH_CONNECTION_FAILED);
        }

        // Check if delegate exists - PassFlowManager may have cleared it after processing terminal state
        if (delegate != null) {
            if (identifier != null) {
                delegate.onConnectionStateChanged(new DeviceConnectionStatus(identifier, connectionState, failReason, message, resultCode));
            } else {
                LogManager.getInstance().debug("Identifier is not provided to generate callback for listener about connection state");
            }
        } else {
            LogManager.getInstance().debug("Delegate is null - callback skipped (likely already processed by PassFlowManager)");
        }

        // Disconnect AFTER delegate callback to avoid race condition
        // Note: PassFlowManager will clear delegate after processing terminal states
        if (shouldDisconnect) {
            disconnect();
        } else if (connectionState == DeviceConnectionStatus.ConnectionState.DISCONNECTED) {
            if (identifier != null) {
                lastConnectionTime.put(identifier, System.currentTimeMillis());

                if (currentConnectedDevices.containsKey(identifier)) {
                    LogManager.getInstance().info("Device (" + identifier + ") is removed from connected devices' list!");
                    DeviceConnection connectedDevice = currentConnectedDevices.get(identifier);

                    // Close connection before remove
                    if (connectedDevice != null && connectedDevice.connection != null) {
                        connectedDevice.connection.close();
                        connectedDevice.connection = null;
                    }

                    currentConnectedDevices.remove(identifier);
                }

                if (currentDevicesInRange.containsKey(identifier)) {
                    LogManager.getInstance().info("Device (" + identifier + ") is removed from list of devices in range");
                    currentDevicesInRange.remove(identifier);
                }
            } else {
                LogManager.getInstance().warn("Identifier is empty, so related operations cannot be done for disconnect!", LogCodes.BLUETOOTH_CONNECTION_FLOW);
            }

            onDisconnectedCompleted();
        }
    }

    private void changeSubscription(boolean enable, String identifier, BluetoothGattCharacteristic forCharacteristic) {
        LogManager.getInstance().debug("Change subscription state for " + forCharacteristic.getUuid().toString() + " with value: " + enable);
        LogManager.getInstance().debug("Descriptor count for characteristic: " + forCharacteristic.getDescriptors().size());

        BluetoothGattDescriptor descriptor = null;

        for (BluetoothGattDescriptor descriptorIterator: forCharacteristic.getDescriptors()) {
            descriptor = descriptorIterator;
        }

        if (descriptor != null) {
            // Check notify property
            if ((forCharacteristic.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                descriptor.setValue(enable ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
            } else {
                LogManager.getInstance().warn("Bluetooth characteristic does not have NOTIFY property!", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            }

            LogManager.getInstance().debug("Adding write descriptor request for " + forCharacteristic.getUuid().toString());
            DeviceConnection connectedDevice = currentConnectedDevices.get(identifier);

            if (connectedDevice != null && connectedDevice.connection != null) {
                writeToDevice(enable, forCharacteristic, descriptor, connectedDevice.connection );
            } else {
                onWriteForDescriptorFailed("Write descriptor is ignored, current connection is null!", null);
            }
        } else {
            onWriteForDescriptorFailed("Change subscription failed, descriptor not found for characteristic", null);
        }
    }

    private void writeToDevice(byte[] data, BluetoothGattCharacteristic characteristic, BluetoothGatt connection) {
        this.writeToDevice(new DeviceWriteItem(data, characteristic, connection));
    }

    private void writeToDevice(boolean notifyEnable, BluetoothGattCharacteristic characteristic, BluetoothGattDescriptor descriptor, BluetoothGatt connection) {
        this.writeToDevice(new DeviceWriteItem(notifyEnable, characteristic, descriptor, connection));
    }

    private void writeToDevice(DeviceWriteItem item) {
        if (item.connection != null) {
            LogManager.getInstance().debug("Write to device > " + (item.useDescriptor ? item.notifyEnable : item.message.length + " bytes"));

            this.mWriteQueue.add(item);
            checkWriteQueue();
        }
    }

    private void onWriteCompleted() {
        this.mWriteActive = false;
        checkWriteQueue();
    }

    private void checkWriteQueue() {
        LogManager.getInstance().debug("Checking write queue for Bluetooth communication. Queue Size: " + mWriteQueue.size() + ", IsWriteActive: " + mWriteActive);

        if (this.activeContext == null) {
            LogManager.getInstance().warn("BluetoothManager: activeContext is null in checkWriteQueue. Initialization may be missing.", LogCodes.BLUETOOTH_MISSING_CONTEXT);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && this.activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        if (this.mWriteQueue.size() > 0 && !this.mWriteActive) {
            // Get next item from queue to send
            DeviceWriteItem currentItem = this.mWriteQueue.remove();

            // Set active flag true to prevent sending another data packet before complete current one
            this.mWriteActive = true;

            if (currentItem.useDescriptor) {
                LogManager.getInstance().debug("Writing data to device for descriptor");

                if (currentItem.connection.setCharacteristicNotification(currentItem.characteristic, currentItem.notifyEnable)) {
                    try {
                        if (currentItem.connection.writeDescriptor(currentItem.descriptor)) {
                            LogManager.getInstance().debug("Set notify " + currentItem.notifyEnable + " is completed | Characteristic UUID: " + currentItem.characteristic.getUuid().toString());
                        } else {
                            onWriteForDescriptorFailed("Failed to set notification subscription! - WriteDescriptor return false", currentItem.connection);
                        }
                    } catch (Exception ex) {
                        onWriteForDescriptorFailed("Failed to set notification subscription with error: " + ex.getLocalizedMessage(), currentItem.connection);
                    }

                } else {
                    onWriteForDescriptorFailed("Failed to set notification subscription! - SetCharacteristicNotification return false", currentItem.connection);
                }
            } else {
                LogManager.getInstance().debug("Writing data to device for characteristic");

                currentItem.characteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                currentItem.characteristic.setValue(currentItem.message);

                boolean isAccepted = currentItem.connection.writeCharacteristic(currentItem.characteristic);

                if (!isAccepted && currentItem.macSession != null) {
                    // Nothing has left the phone, so the message is still incomplete
                    this.mWriteActive = false;
                    failMacSession((MacSession) currentItem.macSession, AttemptFailure.notSent());
                }
            }
        }
    }

    private void onWriteForDescriptorFailed(String logMessage, BluetoothGatt connection) {
        LogManager.getInstance().warn(logMessage, LogCodes.BLUETOOTH_COMMUNICATION_FLOW);

        if (connection != null && connection.getDevice() != null) {
            onConnectionStateChanged(connection.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
        } else {
            onConnectionStateChanged(null, DeviceConnectionStatus.ConnectionState.FAILED);
        }

        onWriteCompleted();
    }

    private void processChallengeResult(String deviceIdentifier, BLEDataContent result) {
        // Only present when the device answered the result code request type, so
        // it is null for every older device
        String resultCode = readResultCode(result.data);
        // Read the same way for success and failure: the device sends no text on
        // success today, but this carries it through as soon as it does
        String message = result.data != null && result.data.containsKey("message") ? (String) result.data.get("message") : null;

        if (result.result == DataTypes.RESULT.Succeed) {
            LogManager.getInstance().info("Device reported successful pass with code: " + (resultCode != null ? resultCode : "None"));

            onConnectionStateChanged(deviceIdentifier, DeviceConnectionStatus.ConnectionState.CONNECTED, null, message, resultCode);
            LogManager.getInstance().info("Disconnecting from device after successful process of passing!");
            disconnect();
        } else {
            onConnectionStateChanged(
                    deviceIdentifier,
                    DeviceConnectionStatus.ConnectionState.FAILED,
                    result.data != null && result.data.containsKey("reason") ? (Integer) result.data.get("reason") : null,
                    message,
                    resultCode);
        }
    }

    /**
     * Read the result code out of a parsed device packet.
     *
     * The value is passed through without being interpreted: the list is open
     * ended and the device forwards third party codes verbatim, so a code this
     * SDK version has never seen must survive untouched. Only padding is stripped
     * and a blank field becomes null.
     */
    private String readResultCode(HashMap<String, Object> data) {
        if (data == null || !data.containsKey("code")) {
            return null;
        }

        Object rawCode = data.get("code");

        if (!(rawCode instanceof String)) {
            return null;
        }

        String code = ((String) rawCode).replace("\0", "").trim();

        return code.isEmpty() ? null : code;
    }

    private byte[] generateChallengeResponse(byte[] challenge, byte[] iv, DeviceConnectionInfo deviceInfo, boolean supportsResultCode) {
        byte[] encryptedChallenge = CryptoManager.getInstance().encryptBytesWithIV(ConfigurationManager.getInstance().getPrivateKey(), deviceInfo.publicKey, challenge, iv);

        return LegacyChallengeResponse.build(currentConfiguration, ConfigurationManager.getInstance().getInstallationId(), supportsResultCode, encryptedChallenge);
    }

    // Mac+ Flow

    /** A single message on a single connection */
    private static class MacSession {
        final BluetoothGatt                 connection;
        final BluetoothGattCharacteristic   characteristic;
        final MacBleTransfer                transfer;
        /** The device logs the same value, it is not a secret */
        final String                        connectionId;
        final long                          startedAt = SystemClock.elapsedRealtime();

        MacSession(BluetoothGatt connection, BluetoothGattCharacteristic characteristic, byte[] challenge) {
            this.connection     = connection;
            this.characteristic = characteristic;
            this.transfer       = new MacBleTransfer(challenge);
            this.connectionId   = String.format("%02x%02x%02x%02x", challenge[0], challenge[1], challenge[2], challenge[3]);
        }

        String getLogDetails() {
            return ", connection: " + connectionId + ", elapsed: " + (SystemClock.elapsedRealtime() - startedAt) + "ms";
        }
    }

    private void startMacSession(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] challenge) {
        final MacSession session = new MacSession(gatt, characteristic, challenge);
        macSession = session;

        LogManager.getInstance().info("Device supports Mac+ flow, connection: " + session.connectionId);

        onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.MAC_PLUS_STARTED);

        if (macSession != session) {
            return;
        }

        if (currentConfiguration.credentials == null) {
            failMacSession(session, AttemptFailure.notSent());
            return;
        }

        currentConfiguration.credentials.whenReady(new CredentialManager.Listener() {
            @Override
            public void onCompleted(Map<String, String> fields) {
                if (macSession != session) {
                    return;
                }

                if (fields == null) {
                    failMacSession(session, AttemptFailure.credentialsUnavailable());
                } else {
                    sendMacMessage(session, fields);
                }
            }
        });
    }

    private void sendMacMessage(MacSession session, Map<String, String> appFields) {
        DeviceConnection        connectedDevice = currentConnectedDevices.get(session.connection.getDevice().getAddress());
        DeviceConnectionInfo    deviceInfo      = connectedDevice != null ? currentConfiguration.deviceList.get(connectedDevice.serviceUUID.toLowerCase()) : null;

        if (deviceInfo == null) {
            LogManager.getInstance().error("Message cannot be prepared because of empty stored device definition", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            failMacSession(session, AttemptFailure.notSent());
            return;
        }

        try {
            ConfigurationManager    configuration   = ConfigurationManager.getInstance();
            byte[]                  devicePublicKey = Base64.decode(deviceInfo.publicKey, Base64.NO_WRAP);
            String                  employeeProof   = null;

            try {
                employeeProof = MacBleMessage.employeeProof(
                        Base64.decode(configuration.getPrivateKey(), Base64.NO_WRAP), devicePublicKey,
                        session.transfer.challenge, appFields.get(CredentialValidator.REQUEST_ID_FIELD), currentConfiguration.qrCodeId);
            } catch (Exception ex) {
                // Optional field, the pass does not depend on it
                LogManager.getInstance().warn("Employee proof could not be prepared", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            }

            Map<String, String> body = MacRequest.bluetoothBody(appFields, currentConfiguration.qrCodeId, SdkInfo.VERSION,
                    configuration.getAppVersion(), configuration.getInstallationId());

            byte[] content = MacBleMessage.content(body, currentConfiguration.dataUserId, employeeProof);

            List<byte[]> frames = MacBleMessage.encrypt(content, devicePublicKey, session.transfer.challenge, currentMtu);

            LogManager.getInstance().info("Message is ready, content length: " + content.length + ", MTU: " + currentMtu + ", writes: " + frames.size()
                    + ", employee proof: " + (employeeProof != null ? "Set" : "Empty")
                    + ", request: " + appFields.get(CredentialValidator.REQUEST_ID_FIELD) + session.getLogDetails());

            session.transfer.start(frames);
        } catch (MacBleMessage.TooLargeException ex) {
            LogManager.getInstance().warn(ex.getMessage(), LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            failMacSession(session, AttemptFailure.notSent());
            return;
        } catch (Exception ex) {
            LogManager.getInstance().error("Message could not be prepared: " + ex.getClass().getSimpleName(), LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            failMacSession(session, AttemptFailure.notSent());
            return;
        }

        startMacTimer(session, MAC_TRANSFER_TIMEOUT_MS);
        writeNextMacFrame(session);
    }

    private void writeNextMacFrame(MacSession session) {
        byte[] frame = session.transfer.next();

        if (frame == null) {
            LogManager.getInstance().info("Message is delivered, waiting for the result" + session.getLogDetails());
            return;
        }

        if (session.transfer.isHandedOver()) {
            // The device may start processing as soon as it gets the last part
            startMacTimer(session, MAC_RESULT_TIMEOUT_MS);
        }

        DeviceWriteItem item = new DeviceWriteItem(frame, session.characteristic, session.connection);
        item.macSession = session;
        writeToDevice(item);
    }

    private void onMacResult(MacSession session, byte[] packet) {
        MacBleMessage.Result result = MacBleMessage.readResult(packet, session.transfer.challenge);

        if (result == null) {
            LogManager.getInstance().warn("Result of another connection is ignored", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            return;
        }

        LogManager.getInstance().info("Device reported result: " + (result.succeeded ? "Succeed" : "Failed") + ", code: " + (result.code != null ? result.code : "None") + ", status: " + result.httpStatus + session.getLogDetails());

        if (result.succeeded) {
            clearMacSession();

            if (delegate != null) {
                delegate.onConnectionStateChanged(DeviceConnectionStatus.macPlusSucceeded(session.connection.getDevice().getAddress(), result.code, result.httpStatus));
            }

            disconnect();
        } else {
            failMacSession(session, AttemptFailure.deviceRejected(result.code, result.httpStatus));
        }
    }

    private void failMacSession(MacSession session, AttemptFailure failure) {
        if (macSession != session) {
            return;
        }

        clearMacSession();
        LogManager.getInstance().warn("Mac+ flow has failed: " + failure.kind + ", code: " + (failure.code != null ? failure.code : "None") + ", message handed over: " + session.transfer.isHandedOver() + session.getLogDetails(), LogCodes.BLUETOOTH_CONNECTION_FAILED);

        if (delegate != null) {
            delegate.onConnectionStateChanged(DeviceConnectionStatus.macPlusFailed(session.connection.getDevice().getAddress(), failure));
        }

        disconnect();
    }

    private void clearMacSession() {
        macSession = null;
        mainHandler.removeCallbacksAndMessages(MAC_TIMER_TOKEN);
    }

    private void startMacTimer(final MacSession session, final long timeout) {
        mainHandler.removeCallbacksAndMessages(MAC_TIMER_TOKEN);
        mainHandler.postAtTime(new Runnable() {
            @Override
            public void run() {
                LogManager.getInstance().warn("Mac+ flow has reached its time limit: " + timeout + "ms", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                failMacSession(session, session.transfer.interruption());
            }
        }, MAC_TIMER_TOKEN, SystemClock.uptimeMillis() + timeout);
    }

    private void changeCommunicationState(String identifier, boolean start, int rssiValue) {
        if (currentConnectedDevices.containsKey(identifier)) {
            DeviceConnection connectedDevice = currentConnectedDevices.get(identifier);

            if (connectedDevice != null) {
                String communicationState = start ? "Starting" : "Ending";
                String subscriptionState = start ? "Subscribe" : "Unsubscribe";

                LogManager.getInstance().debug(communicationState + " communication with " + identifier + " at RSSI: " + rssiValue);

                for (BluetoothGattCharacteristic characteristic :
                        connectedDevice.characteristics.values()) {
                    LogManager.getInstance().debug(subscriptionState + " for characteristic: " + characteristic.getUuid().toString());
                    changeSubscription(start, identifier, characteristic);
                }
            } else {
                LogManager.getInstance().warn("Device identifier could not be found in connected devices list", LogCodes.BLUETOOTH_CONNECTION_FLOW);
                onConnectionStateChanged(identifier, DeviceConnectionStatus.ConnectionState.FAILED);
            }
        }
    }


    // Broadcast Receivers

    private final BroadcastReceiver mBLEStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final String action = intent.getAction();

            if (action != null && action.equals(BluetoothAdapter.ACTION_STATE_CHANGED)) {
                final int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                updateBLECapability(state);
            }
        }
    };

    // Callbacks

    private ScanCallback mPeripheralScanCallback = new ScanCallback() {
        @Override
        public void onScanFailed(int errorCode) {
            LogManager.getInstance().error("Bluetooth scanning failed! Error Code: " + errorCode, LogCodes.BLUETOOTH_SCANNING_FLOW);
            super.onScanFailed(errorCode);
        }

        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (isScanningActive) {
                if (!isConnectionActive) {
                    if (filterServiceUUIDs == null || filterServiceUUIDs.size() == 0) {
                        LogManager.getInstance().debug("There is no service UUID filter, ignore scan result!");
                        super.onScanResult(callbackType, result);
                        return;
                    }

                    ScanRecord scanRecord = result.getScanRecord();

                    if (scanRecord == null) {
                        LogManager.getInstance().debug("Scan result is empty, ignore this one!");
                        super.onScanResult(callbackType, result);
                        return;
                    }

                    String  armonDeviceName     = scanRecord.getDeviceName();
                    String  foundServiceUUID    = "";
                    boolean hasValidServiceUUID = false;

                    List<ParcelUuid> recordServiceUUIDs = scanRecord.getServiceUuids();

                    if (recordServiceUUIDs != null && recordServiceUUIDs.size() > 0) {
                        for (ParcelUuid uuid : recordServiceUUIDs) {
                            if (uuid.getUuid() != null && filterServiceUUIDs.contains(uuid.getUuid())) {
                                hasValidServiceUUID = true;
                                foundServiceUUID    = uuid.getUuid().toString();
                            }
                        }
                    } else {
                        LogManager.getInstance().debug("Found device has no service uuid, ignore this one! | " + armonDeviceName);
                        super.onScanResult(callbackType, result);
                        return;
                    }

                    if (!hasValidServiceUUID) {
                        LogManager.getInstance().debug("Peripheral found with unknown service UUID, ignore scan result! | " + armonDeviceName);
                        super.onScanResult(callbackType, result);
                        return;
                    }

                    LogManager.getInstance().debug("Discovered peripheral (" + armonDeviceName + ") at " + result.getRssi());

                    if (currentConfiguration == null) {
                        LogManager.getInstance().debug("Connection configuration is not defined yet!");
                    } else {
                        if (result.getRssi() < 0 && result.getRssi() > -95) {
                            // Device in range for specified RSSI limit

                            // Check device added to list before
                            if (!currentDevicesInRange.containsKey(result.getDevice().getAddress())) {
                                if (lastConnectionTime.containsKey(result.getDevice().getAddress())) {
                                    Long lastConnection = lastConnectionTime.get(result.getDevice().getAddress());
                                    long currentTime = System.currentTimeMillis();

                                    if (lastConnection != null) {
                                        double elapsedTime = (currentTime - lastConnection) / 1000.0;

                                        if (elapsedTime < 5) {
                                            LogManager.getInstance().debug("Device is ignored because of reconnection timeout, elapsed time: " + elapsedTime);
                                            super.onScanResult(callbackType, result);
                                            return;
                                        }
                                    }
                                }

                                currentDevicesInRange.put(result.getDevice().getAddress(), new DeviceInRange(foundServiceUUID, result.getDevice()));
                                LogManager.getInstance().debug("Peripheral is added to device list, current device count: " + currentDevicesInRange.size());

                                connectToDevice(result.getDevice().getAddress());
                            }

                        } else if (result.getRssi() != 127) {
                            if (currentDevicesInRange.containsKey(result.getDevice().getAddress())) {
                                currentDevicesInRange.remove(result.getDevice().getAddress());

                                LogManager.getInstance().debug("Peripheral is removed from device list, current device count: " + currentDevicesInRange.size());
                            }
                        }
                    }
                }
            } else {
                LogManager.getInstance().debug("Scanning active flag is false now, scan result is ignored");
            }

            super.onScanResult(callbackType, result);
        }
    };

    /** Events arrive on a binder thread, the flow runs only on the main thread */
    private final BluetoothGattCallback mBluetoothGattCallback = new BluetoothGattCallback()
    {
        @Override
        public void onConnectionStateChange(final BluetoothGatt gatt, final int status, final int newState) {
            mainHandler.post(new Runnable() { @Override public void run() { handleConnectionStateChange(gatt, status, newState); } });
        }

        @Override
        public void onMtuChanged(final BluetoothGatt gatt, final int mtu, final int status) {
            mainHandler.post(new Runnable() { @Override public void run() { handleMtuChanged(gatt, mtu, status); } });
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt gatt, final int status) {
            mainHandler.post(new Runnable() { @Override public void run() { handleServicesDiscovered(gatt, status); } });
        }

        @Override
        public void onCharacteristicWrite(final BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, final int status) {
            mainHandler.post(new Runnable() { @Override public void run() { handleCharacteristicWrite(gatt, status); } });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, final BluetoothGattDescriptor descriptor, final int status) {
            final byte[] value = descriptor.getValue();
            mainHandler.post(new Runnable() { @Override public void run() { handleDescriptorWrite(descriptor, value, status); } });
        }

        @Override
        public void onCharacteristicChanged(final BluetoothGatt gatt, final BluetoothGattCharacteristic characteristic) {
            // The next packet overwrites the value
            final byte[] value = characteristic.getValue() != null ? characteristic.getValue().clone() : null;
            mainHandler.post(new Runnable() { @Override public void run() { handleCharacteristicChanged(gatt, characteristic, value); } });
        }
    };

    private void handleConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        String state;

        switch (newState) {
            case BluetoothProfile.STATE_CONNECTED:
                state = "Connected";
                break;
            case BluetoothProfile.STATE_CONNECTING:
                state = "Connecting";
                break;
            case BluetoothProfile.STATE_DISCONNECTING:
                state = "Disconnecting";
                break;
            case BluetoothProfile.STATE_DISCONNECTED:
                state = "Disconnected";
                break;
            default:
                state = "Unknown";
        }

        LogManager.getInstance().info("Connection state changed, new state: " + state + ", status: " + (status == BluetoothGatt.GATT_SUCCESS ? "Succeed" : "Failed (" + status + ")"));

        if (newState == BluetoothProfile.STATE_CONNECTED) {
            LogManager.getInstance().info("Connected to " + gatt.getDevice().getName());

            // Change MTU size for large packets
            currentMtu = DEFAULT_MTU;
            gatt.requestMtu(185);
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            LogManager.getInstance().info("Disconnected from " + gatt.getDevice().getName());

            DeviceConnection current = currentConnectedDevices.get(gatt.getDevice().getAddress());

            if (current == null || current.connection != gatt) {
                // Belongs to a previous scan, must not affect the active one
                lastConnectionTime.put(gatt.getDevice().getAddress(), System.currentTimeMillis());
                gatt.close();
                return;
            }

            mWriteActive = false;
            mWriteQueue.clear();

            if (macSession != null && macSession.connection == gatt) {
                failMacSession(macSession, macSession.transfer.interruption());
                // The message was given to this connection, it is never repeated
                onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.DISCONNECTED);
                return;
            }

            if (status == 133 && mReconnectCount < 2 && shouldAllowReconnect) {
                LogManager.getInstance().info("Try reconnection to " + gatt.getDevice().getName());

                isConnectionActive = false;
                mReconnectCount++;
                gatt.close();
                connectToDevice(gatt.getDevice().getAddress());
            } else {
                if (status == 133 && !shouldAllowReconnect) {
                    LogManager.getInstance().info("Reconnection blocked - manual disconnect requested");
                }
                onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.DISCONNECTED);
            }
        }
    }

    private void handleMtuChanged(BluetoothGatt gatt, int mtu, int status) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activeContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            LogManager.getInstance().info("Missing BluetoothScan permission!");
            return;
        }

        if(status == BluetoothGatt.GATT_SUCCESS) {
            LogManager.getInstance().debug("MTU size changed successfully: " + mtu);
            currentMtu = mtu;
            LogManager.getInstance().debug("Starting discover services...");

            gatt.discoverServices();
        }
        else {
            LogManager.getInstance().error("Changing MTU size failed! Status: " + status, LogCodes.BLUETOOTH_CONNECTION_FLOW);
            onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
        }
    }

    private void handleServicesDiscovered(BluetoothGatt gatt, int status) {
        LogManager.getInstance().debug("Service discovered with status: " + status);

        if (gatt.getServices() == null || gatt.getServices().isEmpty()) {
            LogManager.getInstance().warn("List of peripheral services is empty for " + gatt.getDevice().getAddress(), LogCodes.BLUETOOTH_CONNECTION_FLOW);
            onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
            return;
        }

        for (BluetoothGattService service: gatt.getServices()) {
            if (filterServiceUUIDs.contains(service.getUuid())) {
                LogManager.getInstance().debug("Service found for peripheral (" + gatt.getDevice().getAddress() + "), UUID: " + service.getUuid().toString());

                DeviceConnection device = currentConnectedDevices.get(gatt.getDevice().getAddress());

                if (device != null) {
                    for (BluetoothGattCharacteristic characteristicIterator : service.getCharacteristics()) {
                        if (filterCharacteristicUUIDs.contains(characteristicIterator.getUuid())) {
                            LogManager.getInstance().debug("Characteristic found for peripheral (" + gatt.getDevice().getAddress() + "), UUID: " + characteristicIterator.getUuid().toString());

                            LogManager.getInstance().debug("Store characteristic with UUID: " + characteristicIterator.getUuid().toString());
                            device.characteristics.put(characteristicIterator.getUuid().toString(), characteristicIterator);
                        }
                    }

                    if (currentConfiguration != null) {
                        LogManager.getInstance().debug("Auto subscribe for modes other than passing with close phone");
                        changeCommunicationState(gatt.getDevice().getAddress(), true, 0);
                    }
                } else {
                    LogManager.getInstance().warn("Device cannot be found in connected devices list, stop process!", LogCodes.BLUETOOTH_CONNECTION_FLOW);
                    onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
                }
            }
        }
    }

    private void handleCharacteristicWrite(BluetoothGatt gatt, int status) {
        DeviceConnection current = currentConnectedDevices.get(gatt.getDevice().getAddress());

        if (current == null || current.connection != gatt) {
            // Belongs to a previous scan, must not release the queue of the active one
            return;
        }

        MacSession session = macSession != null && macSession.connection == gatt ? macSession : null;

        if (status == BluetoothGatt.GATT_SUCCESS) {
            LogManager.getInstance().debug("Write to device for characteristic completed successfully!");
        } else {
            LogManager.getInstance().error("Write to device for characteristic failed! Status: " + status, LogCodes.BLUETOOTH_CONNECTION_FLOW);
        }

        onWriteCompleted();

        if (session != null) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                writeNextMacFrame(session);
            } else {
                failMacSession(session, session.transfer.interruption());
            }
        }
    }

    private void handleDescriptorWrite(BluetoothGattDescriptor descriptor, byte[] dataValue, int status) {
        if(dataValue == null) {
            LogManager.getInstance().debug("Descriptor value is empty on this go-round");
            onWriteCompleted();
            return;
        }

        // 0x01 - Subscribe
        // 0x00 - Unsubscribe

        if (dataValue[0] == 0x01) {
            LogManager.getInstance().debug("Subscribed to characteristic: " + descriptor.getCharacteristic().getUuid().toString());
        } else if (dataValue[0] == 0x00) {
            LogManager.getInstance().debug("Unsubscribed from characteristic: " + descriptor.getCharacteristic().getUuid().toString());
        }

        if (status == BluetoothGatt.GATT_SUCCESS) {
            LogManager.getInstance().debug("Write to device for descriptor completed successfully!");
        } else {
            LogManager.getInstance().error("Write to device for descriptor failed! Status: " + status, LogCodes.BLUETOOTH_CONNECTION_FLOW);
        }

        onWriteCompleted();
    }

    private void handleCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] receivedData) {
        try {
            if (receivedData == null || receivedData.length == 0) {
                LogManager.getInstance().error("Value that received from characteristic is empty, disconnect now", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
                return;
            } else {
                LogManager.getInstance().debug("New value received from characteristic");
                LogManager.getInstance().debug("Received data length: " + receivedData.length);
            }

            if (!currentConnectedDevices.containsKey(gatt.getDevice().getAddress())) {
                LogManager.getInstance().warn("Value received but peripheral is not in connected devices' list, ignore data!", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                return;
            }

            if (MacBleMessage.isResult(receivedData)) {
                if (macSession != null && macSession.connection == gatt) {
                    onMacResult(macSession, receivedData);
                }
                return;
            }

            if (macSession != null) {
                // Only the result is expected after the challenge
                return;
            }

            byte[] macChallenge = MacBleMessage.readChallenge(receivedData);

            if (macChallenge != null) {
                startMacSession(gatt, characteristic, macChallenge);
                return;
            }

            BLEDataContent result = DataParserUtil.getInstance().parse(receivedData);

            if (result != null) {
                if (result.type == DataTypes.TYPE.AuthChallengeForPublicKey) {
                    try {
                        String deviceId = result.data.containsKey("deviceId") ? result.data.get("deviceId").toString() : "";

                        DeviceConnection        connectedDevice         = currentConnectedDevices.get(gatt.getDevice().getAddress());
                        DeviceConnectionInfo    deviceConnectionInfo    = currentConfiguration.deviceList.get(connectedDevice.serviceUUID.toLowerCase());

                        if (connectedDevice != null && deviceConnectionInfo != null) {
                            LogManager.getInstance().debug("Auth challenge received, device id: " + deviceId);

                            // Capability byte is absent on older firmware. It is
                            // read per connection and never cached: the same user
                            // meets terminals running different firmware versions.
                            int capabilities = result.data.containsKey("capabilities") ? (Integer) result.data.get("capabilities") : 0;
                            boolean supportsResultCode = (capabilities & PacketHeaders.PROTOCOLV2.CAPABILITY.RESULT_CODE) != 0;

                            LogManager.getInstance().info("Device uses the previous flow, capabilities: " + String.format("%02X", capabilities) + ", result code supported: " + supportsResultCode);

                            byte[] resultData = generateChallengeResponse(
                                    result.data.containsKey("challenge") ? ConverterUtil.hexStringToBytes(result.data.get("challenge").toString()) : new byte[0],
                                    result.data.containsKey("iv") ? ConverterUtil.hexStringToBytes(result.data.get("iv").toString()) : new byte[0],
                                    deviceConnectionInfo,
                                    supportsResultCode
                            );

                            writeToDevice(resultData, characteristic, connectedDevice.connection);
                        } else {
                            LogManager.getInstance().error("Generate challenge response failed because of empty stored device definition", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                            onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
                        }
                    } catch (Exception ex) {
                        LogManager.getInstance().error("Generate challenge response failed with error: " + ex.getLocalizedMessage(), LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                        onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
                    }
                } else if (result.type == DataTypes.TYPE.AuthChallengeResult) {
                    processChallengeResult(gatt.getDevice().getAddress(), result);
                } else {
                    LogManager.getInstance().warn("Unknown data type received from device, disconnect now!", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                    onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
                }

            } else {
                LogManager.getInstance().warn("Unknown data received from device, disconnect now!", LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
                onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
            }
        } catch (Exception ex) {
            LogManager.getInstance().error("Handle data that received from device failed! " + ex.getLocalizedMessage(), LogCodes.BLUETOOTH_COMMUNICATION_FLOW);
            onConnectionStateChanged(gatt.getDevice().getAddress(), DeviceConnectionStatus.ConnectionState.FAILED);
        }
    }
}
