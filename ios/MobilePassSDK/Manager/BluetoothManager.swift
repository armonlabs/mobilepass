//
//  BluetoothManager.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 8.02.2021.
//

import Foundation
import CoreBluetooth

class BluetoothManager: NSObject {
    
    // MARK: Singleton
    
    static let shared = BluetoothManager()
    private override init() {
        super.init()
    }
    
    // MARK: Fields
    
    public var onScanningStarted:           (() -> ())?
    public var onConnectionStateChanged:    ((DeviceConnectionStatus) -> ())?
    public var onBleStateChanged:           ((DeviceCapability) -> ())?
    
    private var bluetoothState:             DeviceCapability?
    
    private var filterServiceUUIDs:         [CBUUID] = []
    private var filterCharacteristicUUIDs:  [CBUUID] = []
    
    private var currentDevicesInRange:      Dictionary<String, DeviceInRange> = [:]
    private var currentConnectedDevices:    Dictionary<String, DeviceConnection> = [:]
    private var currentConfiguration:       BLEScanConfiguration?
    private var currentCentralManager:      CBCentralManager!
    
    private var isConnectionActive:         Bool = false
    private var lastConnectionTime:         Dictionary<String, TimeInterval> = [:]
    
    // Session tracking for preventing stale callbacks
    private var activeScanSessionId:        UUID? = nil
    
    /// Limit of the protocol, counted from the start message
    private let macTransferTimeout:         TimeInterval = 10
    /// The device waits up to 20 seconds for the decision of Mac+
    private let macResultTimeout:           TimeInterval = 22
    
    private var macSession:                 MacSession? = nil
    private var macTimer:                   Timer? = nil
    
    
    // MARK: Public Functions
    
    public func setReady() {
        if(self.currentCentralManager == nil) {
            self.readyCentralManager()
        }
    }

    // Returns false if BLE permission has never been requested (notDetermined).
    // Safe to call without creating CBCentralManager — no iOS permission popup triggered.
    public func isPermissionDetermined() -> Bool {
        if #available(iOS 13.1, *) {
            return CBCentralManager.authorization != .notDetermined
        } else {
            return CBPeripheralManager.authorizationStatus() != .notDetermined
        }
    }
    
    /// iOS reports the state shortly after the central manager is created
    var isStateKnown: Bool {
        return bluetoothState != nil
    }
    
    public func getCurrentState() -> DeviceCapability {
        return bluetoothState ?? DeviceCapability(support: false, enabled: false, needAuthorize: false)
    }
    
    public func startScan(configuration: BLEScanConfiguration) {
        LogManager.shared.info(message: "Bluetooth scanner is starting...")
        
        // Check current central manager instance
        setReady()
        
        // Create new scan session ID - iOS specific session tracking
        // This prevents stale callbacks from previous scans
        activeScanSessionId = UUID()
        
        // Ready for new scanning
        clearFieldsForNewScan(configuration: configuration)
        
        // Prepare service and characteristic UUID lists for new scan
        prepareUUIDLists()
        
        LogManager.shared.info(message: "Bluetooth scanner is ready for scanning")
        
        // Check active scanning status
        if(self.currentCentralManager.isScanning) {
            LogManager.shared.info(message: "Bluetooth scanner is already scanning, new starter is ignored!")
            self.onScanningStarted?()
            return
        }
        
        if #available(iOS 13.0, *) {
            let authorizationStatus: CBManagerAuthorization = self.currentCentralManager.authorization
        
            switch authorizationStatus {
            case .allowedAlways:
                LogManager.shared.info(message: "Bluetooth Authorization Status: Allowed Always")
                break
            case .denied:
                LogManager.shared.info(message: "Bluetooth Authorization Status: Denied")
                break
            case .restricted:
                LogManager.shared.info(message: "Bluetooth Authorization Status: Restricted")
                break
            case .notDetermined:
                LogManager.shared.info(message: "Bluetooth Authorization Status: Not Determined")
                break
            @unknown default:
                LogManager.shared.info(message: "Bluetooth Authorization Status: Unknown Default")
            }
            
            if (authorizationStatus == .allowedAlways) {
                if (self.currentCentralManager.state == .poweredOn) {
                    self.onScanningStarted?()
                    LogManager.shared.info(message: "Scanning nearby BLE devices now")
                    self.currentCentralManager.scanForPeripherals(withServices: filterServiceUUIDs,
                                                                  options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
                } else {
                    LogManager.shared.info(message: "Bluetooth authorization status is allowed, but state is not powered on yet")
                }
            } else if (authorizationStatus != .notDetermined) {
                DelegateManager.shared.needPermission(type: NeedPermissionType.NEED_PERMISSION_BLUETOOTH)
            }
        } else {
            // Fallback on earlier versions
        };
    }
    
    public func stopScan(disconnect: Bool) {
        LogManager.shared.info(message: "Bluetooth scanner is stopping...")
        
        if(self.currentCentralManager == nil) {
            LogManager.shared.info(message: "Bluetooth scanner has not been initialized yet, so stop request has been ignored")
            return
        }
        
        if (disconnect) {
            clearMacSession()
        }
        
        // Invalidate scan session - prevents stale callbacks
        activeScanSessionId = nil
        
        self.currentCentralManager.stopScan()
        LogManager.shared.info(message: "Bluetooth scanner has been stopped successfully")
        
        if (disconnect) {
            self.disconnect()
        }
    }
    
    public func connectToDevice(deviceIdentifier: String) {
        LogManager.shared.debug(message: "Connect to device is requested for identifier: \(deviceIdentifier)");
        
        if (self.currentDevicesInRange.index(forKey: deviceIdentifier) == nil) {
            LogManager.shared.warn(message: "Selected device not found in list to connect, device identifier: \(deviceIdentifier)")
            onConnectionStateChanged(identifier: deviceIdentifier, connectionState: .notFound)
            return
        }
        
        if (isConnectionActive) {
            LogManager.shared.warn(message: "Another Bluetooth connection is active now, so new one has been ignored", code: LogCodes.BLUETOOTH_CONNECTION_DUPLICATE)
            return
        }
        
        isConnectionActive = true
        
        onConnectionStateChanged(identifier: deviceIdentifier, connectionState: .connecting)
        
        LogManager.shared.info(message: "Connecting to device with service UUID: \(self.currentDevicesInRange[deviceIdentifier]!.serviceUUID)")
        let deviceInRange: DeviceInRange = self.currentDevicesInRange[deviceIdentifier]!
        
        self.currentCentralManager.connect(deviceInRange.device, options: nil)
    }
    
    public func disconnectFromDevice() {
        self.disconnect()
    }
    
    // MARK: Private Functions
    
    private func readyCentralManager() {
        self.currentCentralManager = CBCentralManager(delegate: self, queue: nil)
        LogManager.shared.info(message: "Bluetooth central manager is created for connection manager")
    }
    
    private func clearFieldsForNewScan(configuration: BLEScanConfiguration) {
        // Set fields for new scanning
        self.currentConfiguration = configuration
        
        // Clear devices that found before
        self.currentDevicesInRange.removeAll()
        
        // Clear devices that stay in connected devices list
        self.currentConnectedDevices.removeAll()
        
        // Clear connection limit flags
        self.isConnectionActive = false
        clearMacSession()
        
        LogManager.shared.debug(message: "Related fields are cleared for new scanning session");
    }
    
    private func prepareUUIDLists() {
        if self.currentConfiguration == nil {
            return
        }
        
        self.filterServiceUUIDs = []
        self.filterCharacteristicUUIDs = []
        
        for uuid in self.currentConfiguration!.deviceList.keys {
            LogManager.shared.debug(message: "Filter services with uuid: \(uuid)")
            
            self.filterServiceUUIDs.append(CBUUID(string: uuid))
            self.filterCharacteristicUUIDs.append(CBUUID(string: UUIDs.CHARACTERISTIC))
        }
    }
    
    private func disconnect() {
        LogManager.shared.info(message: "Disconnect from connected devices is requested");
        
        if(self.currentConnectedDevices.count == 0) {
            LogManager.shared.info(message: "There is no connected device now, disconnection flow is not required")
            return
        }
        
        for key in self.currentConnectedDevices.keys {
            let connectedDevice = self.currentConnectedDevices[key]!
            
            if (connectedDevice.peripheral.state != .connected) {
                LogManager.shared.info(message: "Peripheral exists in connected devices list, but not connected now")
                break
            }
            
            LogManager.shared.info(message: "Disconnecting from peripheral / \(key)")
            self.currentCentralManager.cancelPeripheralConnection(connectedDevice.peripheral)
        }
    }
    
    private func onConnectionStateChanged(identifier: String, connectionState: DeviceConnectionStatus.ConnectionState, failReason: Int? = nil, message: String? = nil, resultCode: String? = nil) {
        LogManager.shared.info(message: "Bluetooth connection state changed for \(identifier) > \(self.getDescriptionOfConnectionState(state: connectionState))");

        // Check if delegate exists - PassFlowManager may have cleared it after processing terminal state
        if self.onConnectionStateChanged != nil {
            self.onConnectionStateChanged?(DeviceConnectionStatus(id: identifier, state: connectionState, failReason: failReason, message: message, resultCode: resultCode))
        } else {
            LogManager.shared.debug(message: "Delegate is nil - callback skipped (likely already processed by PassFlowManager)")
        }
        
        if (connectionState == .failed) {
            LogManager.shared.warn(message: "Bluetooth connection to device has failed", code: LogCodes.BLUETOOTH_CONNECTION_FAILED);
            disconnect()
        } else if (connectionState == .disconnected) {
            self.lastConnectionTime[identifier] = Date().timeIntervalSince1970
            self.isConnectionActive = false
            
            if (self.currentConnectedDevices.index(forKey: identifier) != nil) {
                LogManager.shared.info(message: "Device (\(identifier)) is removed from connected devices' list");
                self.currentConnectedDevices.removeValue(forKey: identifier)
            }
            
            if (self.currentDevicesInRange.index(forKey: identifier) != nil) {
                LogManager.shared.info(message: "Device (\(identifier)) is removed from list of devices in range");
                self.currentDevicesInRange.removeValue(forKey: identifier)
            }
        }
    }
    
    private func getDescriptionOfConnectionState(state: DeviceConnectionStatus.ConnectionState) -> String {
        switch state {
        case .connected:
            return "Connected"
        case .connecting:
            return "Connecting"
        case .disconnected:
            return "Disconnected"
        case .failed:
            return "Failed"
        case .notFound:
            return "NotFound"
        case .macPlusStarted:
            return "MacPlusStarted"
        }
    }
    
}

// MARK: CBCentralManagerDelegate
extension BluetoothManager: CBCentralManagerDelegate {
    
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        var state: String = "";
        
        switch central.state {
        case .unsupported:
            state = "This device does not support Bluetooth Low Energy.";
            self.bluetoothState = DeviceCapability(support: false, enabled: false, needAuthorize: false)
            break;
        case .unauthorized:
            state = "This app is not authorized to use Bluetooth Low Energy.";
            self.bluetoothState = DeviceCapability(support: true, enabled: false, needAuthorize: true)
            break;
        case .poweredOff:
            state = "Bluetooth on this device is currently powered off.";
            self.bluetoothState = DeviceCapability(support: true, enabled: false, needAuthorize: false)
            break;
        case .resetting:
            state = "The BLE Manager is resetting; a state update is pending.";
            self.bluetoothState = DeviceCapability(support: true, enabled: false, needAuthorize: false)
            break;
        case .poweredOn:
            state = "Bluetooth LE is turned on and ready for communication.";
            self.bluetoothState = DeviceCapability(support: true, enabled: true, needAuthorize: false)
            break;
        case .unknown:
            state = "The state of the BLE Manager is unknown.";
            self.bluetoothState = DeviceCapability(support: false, enabled: false, needAuthorize: false)
            break;
        default:
            state = "The state of the BLE Manager is unknown.";
            self.bluetoothState = DeviceCapability(support: false, enabled: false, needAuthorize: false)
            break;
        }
        
        LogManager.shared.info(message: state)
        
        if central.state != .poweredOn, let session = macSession {
            // There is no separate disconnection event in this case
            failMacSession(session, failure: session.transfer.interruption)
        }
        
        self.onBleStateChanged?(self.bluetoothState!)
    }
    
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String : Any], rssi RSSI: NSNumber) {
        // iOS specific: Guard against stale scan session callbacks
        // CBCentralManager delegate persists across scans
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring peripheral discovery - no active scan session")
            return
        }
        
        if (self.isConnectionActive) {
            return
        }
        
        let armonDeviceName = advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? "EMPTY"
        LogManager.shared.debug(message: "Discovered peripheral (\(armonDeviceName)) at \(RSSI.stringValue)")
        
        if (self.currentConfiguration == nil) {
            LogManager.shared.debug(message: "Connection configuration is not defined yet!")
        } else {
            if(RSSI.intValue < 0 && RSSI.intValue > -95) {
                // Device in range for specified RSSI limit
                
                // Check device is added to list before
                if (self.currentDevicesInRange.index(forKey: peripheral.identifier.uuidString) == nil) {
                    if (self.lastConnectionTime.index(forKey: peripheral.identifier.uuidString) != nil) {
                        let lastConnection = self.lastConnectionTime[peripheral.identifier.uuidString]
                        if (lastConnection != nil) {
                            let elapsedTime = Date().timeIntervalSince1970 - lastConnection!
                            
                            if (elapsedTime < 5) {
                                LogManager.shared.debug(message: "Device is ignored because of reconnection timeout, elapsed time: \(elapsedTime.description)")
                                return
                            }
                        }
                    }
                    
                    self.currentDevicesInRange[peripheral.identifier.uuidString] = DeviceInRange(serviceUUID: "", bluetoothDevice: peripheral)
                    LogManager.shared.debug(message: "Peripheral is added to device list, current device count: \(self.currentDevicesInRange.count)")
                    
                    connectToDevice(deviceIdentifier: peripheral.identifier.uuidString)
                }
            } else if (RSSI.intValue != 127) {
                if (self.currentDevicesInRange.index(forKey: peripheral.identifier.uuidString) != nil) {
                    self.currentDevicesInRange.removeValue(forKey: peripheral.identifier.uuidString)
                    LogManager.shared.debug(message: "Peripheral is removed from device list, current device count: \(self.currentDevicesInRange.count)")
                }
            }
        }
    }
    
    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        // iOS specific: Verify this connection belongs to active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring connection - no active scan session")
            // Disconnect stale connection from previous scan
            central.cancelPeripheralConnection(peripheral)
            return
        }
        
        LogManager.shared.info(message: "Connected to \(peripheral.getName())")
        
        // Set event listener
        peripheral.delegate = self;
        
        // Discover related services
        LogManager.shared.debug(message: "Looking for predefined services of peripheral...")
        peripheral.discoverServices(self.filterServiceUUIDs)
    }
    
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if (error != nil){
            LogManager.shared.warn(message: "Disconnected from \(peripheral.getName()) with error: \(error!.localizedDescription)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
        } else {
            LogManager.shared.info(message: "Disconnected from \(peripheral.getName())")
        }
        
        if let session = macSession, session.peripheral === peripheral {
            failMacSession(session, failure: session.transfer.interruption)
        }
        
        // Note: Disconnect can happen after scan session ends - that's normal
        // Only notify if we have an active session
        if activeScanSessionId != nil {
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .disconnected)
        } else {
            LogManager.shared.debug(message: "Disconnect notification ignored - no active session")
        }
    }
    
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        // iOS specific: Only process if we have active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring connection failure - no active scan session")
            return
        }
        
        if (error != nil) {
            LogManager.shared.error(message: "Failed to connect, error: \(error!.localizedDescription)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
        } else {
            LogManager.shared.error(message: "Failed to connect", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
        }
        
        onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
    }
    
}

// MARK: CBPeripheralDelegate
extension BluetoothManager: CBPeripheralDelegate {
    
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        // iOS specific: Verify we're in active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring service discovery - no active scan session")
            return
        }
        
        if (error != nil) {
            LogManager.shared.error(message: "Error on discovering peripheral services: \(error!.localizedDescription)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return
        } else {
            LogManager.shared.debug(message: "Discovering peripheral services completed")
        }
        
        if(peripheral.services == nil || peripheral.services!.isEmpty) {
            LogManager.shared.error(message: "List of peripheral services is empty for \(peripheral.getName())", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return;
        }
        
        for service: CBService in peripheral.services! {
            LogManager.shared.debug(message: "Service found for peripheral (\(peripheral.getName())), UUID: \(service.uuid.uuidString)")
            LogManager.shared.debug(message: "Discover characteristics for service")
            peripheral.discoverCharacteristics(self.filterCharacteristicUUIDs, for: service)
        }
    }
    
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        // iOS specific: Verify we're in active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring characteristic discovery - no active scan session")
            return
        }
        
        if (error != nil) {
            LogManager.shared.error(message: "Error on discovering service characteristics: \(error!.localizedDescription)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return
        } else {
            LogManager.shared.debug(message: "Discovering service characteristics completed for service UUID: \(service.uuid.uuidString)")
        }
        
        if (service.characteristics == nil || service.characteristics!.isEmpty) {
            LogManager.shared.error(message: "Characteristics list is empty, service UUID: \(service.uuid.uuidString)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return
        }
        
        self.currentConnectedDevices[peripheral.identifier.uuidString] = DeviceConnection(peripheral: peripheral, serviceUUID: service.uuid.uuidString)
        
        for characteristic: CBCharacteristic in service.characteristics! {
            LogManager.shared.debug(message: "Characteristic found for peripheral \(peripheral.getName()), UUID: \(characteristic.uuid.uuidString)")
            LogManager.shared.debug(message: "Store characteristic with UUID: \(characteristic.uuid.uuidString)")
            
            self.currentConnectedDevices[peripheral.identifier.uuidString]!.characteristics[characteristic.uuid.uuidString] = characteristic
        }
        
        if (self.currentConfiguration != nil) {
            LogManager.shared.debug(message: "Auto subscribe for modes other than passing with close phone")
            if #available(iOS 10.0, *) {
                changeCommunicationState(identifier: peripheral.identifier.uuidString, start: true, rssiValue: "0")
            } else {
                LogManager.shared.error(message: "iOS version is not valid to change communication state", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
                onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            }
        }
    }
    
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        // iOS specific: Verify we're in active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring write response - no active scan session")
            return
        }
        
        if let session = macSession, session.peripheral === peripheral {
            if let error = error {
                LogManager.shared.error(message: "Sending value to characteristic failed, error: \(error.localizedDescription)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
                failMacSession(session, failure: session.transfer.interruption)
            } else {
                writeNextMacFrame(session)
            }
            return
        }
        
        if (error != nil) {
            LogManager.shared.error(message: "Sending value to characteristic failed, error: \(error!.localizedDescription)")
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
        } else {
            LogManager.shared.debug(message: "Sending value to characteristic completed")
        }
    }
    
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        // iOS specific: Verify we're in active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring value update - no active scan session")
            return
        }
        
        if let error = error, let session = macSession, session.peripheral === peripheral {
            LogManager.shared.error(message: "Receiving value from characteristic failed, error: \(error.localizedDescription)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
            failMacSession(session, failure: session.transfer.interruption)
            return
        }
        
        if (error != nil) {
            LogManager.shared.error(message: "Receiving value from characteristic failed, error: \(error!.localizedDescription)")
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return
        } else {
            LogManager.shared.debug(message: "New value received from characteristic")
        }
        
        if (characteristic.value == nil || characteristic.value!.isEmpty) {
            LogManager.shared.warn(message: "Value that received from characteristic is empty, disconnect now!")
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return
        }
        
        if (self.currentConnectedDevices.index(forKey: peripheral.identifier.uuidString) == nil) {
            LogManager.shared.warn(message: "Value received but peripheral is not in connected devices' list, ignore data!")
            return
        }
        
        let receivedData: Data = characteristic.value!
        
        LogManager.shared.debug(message: "Received data length: \(receivedData.count)")
        
        if MacBleMessage.isResult(receivedData) {
            if let session = macSession, session.peripheral === peripheral {
                onMacResult(session, packet: receivedData)
            }
            return
        }
        
        if macSession != nil {
            // Only the result is expected after the challenge
            return
        }
        
        if let challenge = MacBleMessage.readChallenge(receivedData) {
            startMacSession(peripheral: peripheral, characteristic: characteristic, challenge: challenge)
            return
        }
        
        let result: BLEDataContent? = DataParserUtil.shared.parse(data: receivedData)
        
        if #available(iOS 10.0, *) {
            if (result != nil) {
                if(result!.type == DataTypes.TYPE.AuthChallengeForPublicKey) {
                    
                    let deviceId = result!.data!["deviceId"] as? String ?? ""
                    LogManager.shared.debug(message: "Auth challenge received, device id: \(deviceId)");

                    // Capability byte is absent on older firmware. It is read per
                    // connection and never cached: the same user meets terminals
                    // running different firmware versions.
                    let capabilities = result!.data?["capabilities"] as? Int ?? 0
                    let supportsResultCode = (capabilities & PacketHeaders.PROTOCOLV2.CAPABILITY.RESULT_CODE) != 0

                    LogManager.shared.info(message: "Device uses the previous flow, capabilities: \(String(capabilities, radix: 16)), result code supported: \(supportsResultCode)")

                    do {
                        let deviceConnectionInfo = findDeviceInfo(peripheral: peripheral)

                        if (deviceConnectionInfo != nil) {
                            let resultData: Data? = try generateChallengeResponse(iv:                 (result!.data!["iv"] as? Data)!,
                                                                              deviceInfo:         deviceConnectionInfo!,
                                                                              supportsResultCode: supportsResultCode)
                            
                            peripheral.writeValue(resultData!, for: characteristic, type: .withResponse)
                        } else {
                            LogManager.shared.error(message: "Required device info cannot be found to generate challenge response!")
                            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
                        }
                    } catch {
                        LogManager.shared.error(message: "Generate challenge response failed!")
                        onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
                    }
                } else if (result!.type == DataTypes.TYPE.AuthChallengeResult) {
                    processChallengeResult(deviceIdentifier: peripheral.identifier.uuidString, result: result!)
                } else {
                    LogManager.shared.error(message: "Unknown data type received from device, disconnect now!")
                    onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
                }
            } else {
                LogManager.shared.error(message: "Unknown data received from device, disconnect now!")
                onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            }
        } else {
            LogManager.shared.error(message: "Process flow only available for iOS 10.0 and newer, disconnect now!")
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
        }
    }
    
    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        // iOS specific: Verify we're in active scan session
        guard activeScanSessionId != nil else {
            LogManager.shared.debug(message: "Ignoring notification state change - no active scan session")
            return
        }
        
        if (error != nil) {
            LogManager.shared.error(message: "Error on changing notification state for characteristic (\(characteristic.uuid.uuidString)) > \(error!.localizedDescription)")
            onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .failed)
            return
        }
        
        if (characteristic.isNotifying) {
            LogManager.shared.debug(message: "Subscribed to characteristic: \(characteristic.uuid.uuidString)")
        } else {
            LogManager.shared.debug(message: "Unsubscribed from characteristic: \(characteristic.uuid.uuidString)")
        }
    }
    
    func peripheral(_ peripheral: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        LogManager.shared.warn(message: "Peripheral services are changed!", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
    }
}

@available(iOS 10.0, *)
extension BluetoothManager {
    private func changeCommunicationState(identifier: String, start: Bool, rssiValue: String) {
        if (self.currentConnectedDevices.index(forKey: identifier) != nil) {
            let communicationState: String = start ? "Starting" : "Ending"
            let subscriptionState:  String = start ? "Subscribe" : "Unsubscribe"
            
            LogManager.shared.debug(message: "\(communicationState) communication with \(identifier) at RSSI: \(rssiValue)")
            
            let connectedDevice = self.currentConnectedDevices[identifier]!
            
            for key in connectedDevice.characteristics.keys {
                LogManager.shared.debug(message: "\(subscriptionState) for characteristic: \(key)")
                connectedDevice.peripheral.setNotifyValue(start, for: connectedDevice.characteristics[key]!)
            }
        }
    }
    
    
    private func processChallengeResult(deviceIdentifier: String, result: BLEDataContent) {
        // Only present when the device answered the result code request type,
        // so it is nil for every older device
        let resultCode = BluetoothManager.readResultCode(from: result.data)
        // Read the same way for success and failure: the device sends no text on
        // success today, but this carries it through as soon as it does
        let message = result.data?["message"] as? String

        if (result.result == DataTypes.RESULT.Succeed) {
            LogManager.shared.info(message: "Device reported successful pass with code: \(resultCode ?? "None")")

            self.onConnectionStateChanged?(DeviceConnectionStatus(id: deviceIdentifier, state: DeviceConnectionStatus.ConnectionState.connected, message: message, resultCode: resultCode))

            LogManager.shared.info(message: "Disconnect from device after successful process of passing!")
            self.disconnect()
        } else {
            onConnectionStateChanged(identifier: deviceIdentifier, connectionState: .failed, failReason: result.data?["reason"] as? Int, message: message, resultCode: resultCode)
        }
    }

    /**
     * Read the result code out of a parsed device packet.
     *
     * The value is passed through without being interpreted: the list is open
     * ended and the device forwards third party codes verbatim, so a code this
     * SDK version has never seen must survive untouched. Only padding is
     * stripped and a blank field becomes nil.
     */
    private static func readResultCode(from data: Dictionary<String, Any>?) -> String? {
        guard let rawCode = data?["code"] as? String else {
            return nil
        }

        let code = rawCode
            .replacingOccurrences(of: "\0", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)

        return code.isEmpty ? nil : code
    }
    
    private func findDeviceInfo(peripheral: CBPeripheral) -> DeviceConnectionInfo? {
        guard let connectedDevice = self.currentConnectedDevices[peripheral.identifier.uuidString] else {
            return nil
        }
        
        return self.currentConfiguration?.deviceList[connectedDevice.serviceUUID.lowercased()]
    }
    
    private func generateChallengeResponse(iv: Data, deviceInfo: DeviceConnectionInfo, supportsResultCode: Bool) throws -> Data {
        guard let sharedKey = CryptoManager.shared.getSecret(privateKey: ConfigurationManager.shared.getPrivateKey(), publicKey: deviceInfo.publicKey) else {
            throw MacBleMessage.MessageError.cryptoFailed
        }
        
        return LegacyChallengeResponse.build(configuration: currentConfiguration!,
                                             installationId: ConfigurationManager.shared.getInstallationId(),
                                             supportsResultCode: supportsResultCode,
                                             encryptedResponse: CryptoManager.shared.encodeWithSHA256(plainData: iv + sharedKey))
    }
}

// MARK: Mac+ Flow
extension BluetoothManager {
    
    /// A single message on a single connection
    private class MacSession {
        let peripheral: CBPeripheral
        let characteristic: CBCharacteristic
        let transfer: MacBleTransfer
        /// The device logs the same value, it is not a secret
        let connectionId: String
        private let startedAt = ProcessInfo.processInfo.systemUptime
        
        var logDetails: String {
            return "connection: \(connectionId), elapsed: \(LogManager.milliseconds(since: startedAt))ms"
        }
        
        init(peripheral: CBPeripheral, characteristic: CBCharacteristic, challenge: Data) {
            self.peripheral     = peripheral
            self.characteristic = characteristic
            self.transfer       = MacBleTransfer(challenge: challenge)
            self.connectionId   = challenge.prefix(4).map { String(format: "%02x", $0) }.joined()
        }
    }
    
    private func startMacSession(peripheral: CBPeripheral, characteristic: CBCharacteristic, challenge: Data) {
        let session = MacSession(peripheral: peripheral, characteristic: characteristic, challenge: challenge)
        macSession = session
        
        LogManager.shared.info(message: "Device supports Mac+ flow, connection: \(session.connectionId)")
        
        onConnectionStateChanged(identifier: peripheral.identifier.uuidString, connectionState: .macPlusStarted)
        
        guard macSession === session else { return }
        
        guard let pendingCredentials = currentConfiguration?.credentials else {
            failMacSession(session, failure: .notSent)
            return
        }
        
        pendingCredentials.whenReady { [weak self] fields in
            guard let self = self, self.macSession === session else { return }
            
            if let fields = fields {
                self.sendMacMessage(session, appFields: fields)
            } else {
                self.failMacSession(session, failure: .credentialsUnavailable)
            }
        }
    }
    
    private func sendMacMessage(_ session: MacSession, appFields: [String: String]) {
        guard let scanConfiguration = currentConfiguration, let deviceInfo = findDeviceInfo(peripheral: session.peripheral) else {
            LogManager.shared.error(message: "Message cannot be prepared because of empty stored device definition")
            failMacSession(session, failure: .notSent)
            return
        }
        
        guard let requestId = appFields[CredentialValidator.requestIdField] else {
            LogManager.shared.error(message: "Message cannot be prepared without a request id")
            failMacSession(session, failure: .notSent)
            return
        }
        
        do {
            let configuration = ConfigurationManager.shared
            let employeeProof = MacBleMessage.employeeProof(memberPrivateKey: configuration.getPrivateKey(),
                                                            devicePublicKey: deviceInfo.publicKey,
                                                            challenge: session.transfer.challenge,
                                                            requestId: requestId,
                                                            qrCodeId: scanConfiguration.qrCodeId)
            
            if employeeProof == nil {
                // Optional field, the pass does not depend on it
                LogManager.shared.warn(message: "Employee proof could not be prepared")
            }
            
            let body = MacRequest.bluetoothBody(appFields: appFields,
                                                qrCodeId: scanConfiguration.qrCodeId,
                                                sdkVersion: LogManager.shared.getVersion(),
                                                appVersion: configuration.getAppVersion(),
                                                installationId: configuration.getInstallationId())
            
            let content = try MacBleMessage.content(body: body, memberId: scanConfiguration.dataUserId, employeeProof: employeeProof)
            
            // Length of a single packet, longer writes with response would be split by the system
            let maxWriteLength = session.peripheral.maximumWriteValueLength(for: .withoutResponse)
            
            let frames = try MacBleMessage.encrypt(content: content,
                                                   devicePublicKey: deviceInfo.publicKey,
                                                   challenge: session.transfer.challenge,
                                                   maxWriteLength: maxWriteLength,
                                                   ephemeralKey: CryptoManager.shared.generateKeyPair())
            
            LogManager.shared.info(message: "Message is ready, content length: \(content.count), write length: \(maxWriteLength), writes: \(frames.count), employee proof: \(employeeProof != nil ? "Set" : "Empty"), request: \(requestId), \(session.logDetails)")
            
            session.transfer.start(frames: frames)
        } catch {
            LogManager.shared.warn(message: "Message could not be prepared: \(error)", code: LogCodes.BLUETOOTH_CONNECTION_FLOW)
            failMacSession(session, failure: .notSent)
            return
        }
        
        startMacTimer(session, timeout: macTransferTimeout)
        writeNextMacFrame(session)
    }
    
    private func writeNextMacFrame(_ session: MacSession) {
        guard let frame = session.transfer.next() else {
            LogManager.shared.info(message: "Message is delivered, waiting for the result, \(session.logDetails)")
            return
        }
        
        if session.transfer.isHandedOver {
            // The device may start processing as soon as it gets the last part
            startMacTimer(session, timeout: macResultTimeout)
        }
        
        session.peripheral.writeValue(frame, for: session.characteristic, type: .withResponse)
    }
    
    private func onMacResult(_ session: MacSession, packet: Data) {
        guard let result = MacBleMessage.readResult(packet, challenge: session.transfer.challenge) else {
            LogManager.shared.warn(message: "Result of another connection is ignored")
            return
        }
        
        LogManager.shared.info(message: "Device reported result: \(result.succeeded ? "Succeed" : "Failed"), code: \(result.code ?? "None"), status: \(result.httpStatus ?? 0), \(session.logDetails)")
        
        if result.succeeded {
            clearMacSession()
            onConnectionStateChanged?(DeviceConnectionStatus(id: session.peripheral.identifier.uuidString,
                                                             state: .connected,
                                                             resultCode: result.code,
                                                             httpStatus: result.httpStatus))
            disconnect()
        } else {
            failMacSession(session, failure: .deviceRejected(code: result.code, httpStatus: result.httpStatus))
        }
    }
    
    private func failMacSession(_ session: MacSession, failure: AttemptFailure) {
        guard macSession === session else { return }
        
        clearMacSession()
        LogManager.shared.warn(message: "Mac+ flow has failed: \(failure), message handed over: \(session.transfer.isHandedOver), \(session.logDetails)", code: LogCodes.BLUETOOTH_CONNECTION_FAILED)
        
        onConnectionStateChanged?(DeviceConnectionStatus(id: session.peripheral.identifier.uuidString,
                                                         state: .failed,
                                                         resultCode: failure.code,
                                                         httpStatus: failure.httpStatus,
                                                         macFailure: failure))
        disconnect()
    }
    
    private func clearMacSession() {
        macSession = nil
        macTimer?.invalidate()
        macTimer = nil
    }
    
    private func startMacTimer(_ session: MacSession, timeout: TimeInterval) {
        macTimer?.invalidate()
        macTimer = Timer.scheduledTimer(withTimeInterval: timeout, repeats: false) { [weak self] _ in
            LogManager.shared.warn(message: "Mac+ flow has reached its time limit: \(Int(timeout * 1000))ms")
            self?.failMacSession(session, failure: session.transfer.interruption)
        }
    }
}

extension CBPeripheral {
    func getName() -> String {
        return self.name ?? "UNKNOWN"
    }
}
