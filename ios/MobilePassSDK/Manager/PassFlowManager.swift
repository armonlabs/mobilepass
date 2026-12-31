//
//  PassFlowManager.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 1.06.2023.
//

import Foundation

class PassFlowManager: NSObject {
    
    // MARK: Singleton
    
    static let shared = PassFlowManager()
    private override init() {
        super.init()
        setupBluetoothStateListener()
    }
    
    // MARK: Setup
    
    /**
     * Setup Bluetooth state listener for iOS
     * This is iOS-specific: listens to CoreBluetooth state changes
     * Allows automatic retry when user enables Bluetooth after being prompted
     */
    private func setupBluetoothStateListener() {
        // Listen for Bluetooth state changes to retry when user enables BT
        BluetoothManager.shared.onBleStateChanged = { [weak self] capability in
            guard let self = self else { return }
            
            if self.isWaitingForBLEState {
                self.isWaitingForBLEState = false
                self.executeBluetooth()
                return
            }
            
            // If we were waiting for BLE to be enabled, and now it is enabled
            if self.isWaitingForBLEEnabled && capability.enabled {
                LogManager.shared.info(message: "Bluetooth enabled - retrying Bluetooth execution")
                self.isWaitingForBLEEnabled = false
                
                // Retry Bluetooth action
                self.executeBluetooth()
            }
        }
    }
    
    // MARK: Fields
    
    private var states: [PassFlowState] = []
    private var logStates: [PassFlowState] = []
    private var lastQRCodeId: String? = nil
    private var lastClubId: String? = nil
    
    // State machine
    private var currentState: SDKFlowState = .idle
    private var activeQRCodeContent: QRCodeContent? = nil
    private var actionList: [String] = []
    private var actionCurrent: String = ""
    private var bleTimeoutTimer: Timer? = nil
    private var locationTimeoutTimer: Timer? = nil
    private var bleScanSessionId: UUID? = nil
    private var flowId: UUID? = nil // Changes with every flow, late answers of the previous ones are ignored
    private var isWaitingForBLEEnabled: Bool = false
    private var isWaitingForBLEState: Bool = false
    /// Normally takes a few milliseconds
    private let bleStateTimeout: TimeInterval = 1
    private var lastFailureMessage: String? = nil // Store failure message from BLE or remote access
    private var lastAnswer: AttemptFailure? = nil // Last failure that has a code or an HTTP status
    
    // All state codes are now user-facing - no ignore list needed
    
    // MARK: Public Functions
    
    func clearStates() {
        self.states.removeAll()
        self.logStates.removeAll()
        
        self.lastClubId = nil
        self.lastQRCodeId = nil
        self.currentState = .idle
        self.activeQRCodeContent = nil
        self.actionList.removeAll()
        self.actionCurrent = ""
        
        self.lastFailureMessage = nil
        self.lastAnswer = nil

        closeFlow()
    }
    
    func cancelFlow() {
        // Stop any active Bluetooth scan/connection
        BluetoothManager.shared.stopScan(disconnect: true)
        
        LogManager.shared.info(message: "Pass flow cancelled by app")
        
        // Capture current state info before clearing
        let isRemote: Bool
        switch currentState {
        case .executingRemoteAction, .awaitingLocationVerification:
            isRemote = true
        default:
            isRemote = false
        }
        
        let direction = activeQRCodeContent?.qrCode?.d
        let clubId = activeQRCodeContent?.clubInfo?.i
        let clubName = activeQRCodeContent?.clubInfo?.n
        
        // Clear all states and reset flow (also cancels timeouts)
        clearStates()
        
        // Notify delegate that flow was cancelled (with preserved info)
        DelegateManager.shared.onCompleted(
            resultCode: PassFlowResultCode.CANCEL.rawValue,
            isRemoteAccess: isRemote,
            direction: direction,
            clubId: clubId,
            clubName: clubName
        )
    }
    
    /// Nothing that belongs to the current flow can change the result after this point
    private func closeFlow() {
        cancelBLETimeout()
        cancelLocationTimeout()
        
        flowId = nil
        bleScanSessionId = nil
        isWaitingForBLEEnabled = false
        isWaitingForBLEState = false
        currentState = .idle
        BluetoothManager.shared.onConnectionStateChanged = nil
    }
    
    private func completeFlow(_ resultCode: PassFlowResultCode, isRemoteAccess: Bool, message: String? = nil, code: String? = nil, httpStatus: Int? = nil) {
        LogManager.shared.info(message: "Pass flow is completed, result: \(resultCode.rawValue), method: \(isRemoteAccess ? "Remote" : "Bluetooth"), code: \(code ?? "None"), status: \(httpStatus.map { "\($0)" } ?? "None")")
        
        closeFlow()
        
        DelegateManager.shared.onCompleted(
            resultCode: resultCode.rawValue,
            isRemoteAccess: isRemoteAccess,
            direction: activeQRCodeContent?.qrCode?.d,
            clubId: activeQRCodeContent?.clubInfo?.i,
            clubName: activeQRCodeContent?.clubInfo?.n,
            message: message,
            code: code,
            httpStatus: httpStatus
        )
    }
    
    private func cancelBLETimeout() {
        bleTimeoutTimer?.invalidate()
        bleTimeoutTimer = nil
    }
    
    private func cancelLocationTimeout() {
        locationTimeoutTimer?.invalidate()
        locationTimeoutTimer = nil
    }
    
    func getStates() -> [PassFlowState] {
        return self.states
    }

    func getLogStates() -> [PassFlowState] {
        return self.logStates
    }
    
    func getClubId() -> String? {
        return self.lastClubId
    }
    
    func getQRCodeId() -> String? {
        return self.lastQRCodeId
    }
    
    func getCurrentState() -> SDKFlowState {
        return self.currentState
    }
    
    func getActiveQRContent() -> QRCodeContent? {
        return self.activeQRCodeContent
    }
    
    func addToStates(state: PassFlowStateCode, data: String? = nil) {
        // Prevent duplicate SCAN_QRCODE_NO_MATCH states
        if (state == PassFlowStateCode.QRCODE_NO_MATCH
            && self.states.contains(where: { $0.state == PassFlowStateCode.QRCODE_NO_MATCH.rawValue })) {
            LogManager.shared.debug(message: "No match QR Code state has been added before")
        } else {
            self.states.append(PassFlowState(state: state, data: data))
        }
        
        self.logStates.append(PassFlowState(state: state, data: data, datetime: Date()))
        
        // Notify delegate of state change
        DelegateManager.shared.notifyStateChanged(state: state, data: data)
    }
    
    func setQRData(qrId: String?, clubId: String?) {
        self.lastQRCodeId = qrId
        self.lastClubId = clubId
    }
    
    // MARK: State Machine Functions
    
    func processQRCode(data: String) -> QRCodeProcessResult {
        LogManager.shared.info(message: "Processing QR code data")
        
        // Step 0: Add current states
        if (!ConfigurationManager.shared.isMemberIdValid()) {
            addToStates(state: .DATA_INVALID_MEMBER_ID)
        }
        
        addToStates(state: ConfigurationManager.shared.getQRCodeListState(), data: "QR Codes Count: \(ConfigurationManager.shared.getQRCodesCount().description)")
        
        
        // Step 1: Check if QR code format is valid (basic validation)
        guard !data.isEmpty else {
            addToStates(state: .QRCODE_INVALID_FORMAT, data: "Empty QR code")
            LogManager.shared.warn(message: "QR code data is empty", code: LogCodes.PASSFLOW_QRCODE_READER_INVALID_CONTENT)
            
            // Complete flow with failure
            DelegateManager.shared.onCompleted(resultCode: PassFlowResultCode.FAIL.rawValue, isRemoteAccess: false, direction: nil, clubId: nil, clubName: nil)
            
            return QRCodeProcessResult(isValid: false, errorType: .invalidFormat)
        }
        
        // Step 2: Validate QR code format with regex
        let pattern = "https://(app|sdk)\\.armongate\\.com/(rq|bd|o|s)/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(/[0-2]{1})?$"
        let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive)
        
        guard let match = regex?.firstMatch(in: data, options: [], range: NSRange(location: 0, length: data.utf16.count)) else {
            // Any code can be scanned, its content does not belong to logs or analytics
            addToStates(state: .QRCODE_INVALID_FORMAT)
            LogManager.shared.warn(message: "QR code has invalid format", code: LogCodes.PASSFLOW_QRCODE_READER_INVALID_FORMAT)
            
            // Complete flow with failure
            DelegateManager.shared.onCompleted(resultCode: PassFlowResultCode.FAIL.rawValue, isRemoteAccess: false, direction: nil, clubId: nil, clubName: nil)
            
            return QRCodeProcessResult(isValid: false, errorType: .invalidFormat)
        }
        
        // Step 3: Extract QR code content parts from URL
        var prefix: Substring = ""
        var uuid: Substring = ""
        var direction: Substring = ""
        
        if let prefixRange = Range(match.range(at: 2), in: data) {
            prefix = data[prefixRange]
        }
        
        if let uuidRange = Range(match.range(at: 3), in: data) {
            uuid = data[uuidRange]
        }
        
        if let directionRange = Range(match.range(at: 4), in: data) {
            direction = data[directionRange]
        }
        
        let qrCodeContent = "\(prefix)/\(uuid)\(direction)"
        LogManager.shared.debug(message: "Extracted QR code content: \(qrCodeContent)")
        
        // Step 4: Try to get QR code content from authorized list
        let foundContent = ConfigurationManager.shared.getQRCodeContent(qrCodeData: qrCodeContent)
        
        // Step 5: Check if QR code was found in list
        guard let content = foundContent else {
            // QR code has valid format but not found in authorized list
            addToStates(state: .QRCODE_NO_MATCH, data: qrCodeContent)
            LogManager.shared.warn(message: "QR code not found in authorized list: \(qrCodeContent)", code: LogCodes.PASSFLOW_QRCODE_READER_NO_MATCHING)
            
            // Complete flow with failure
            DelegateManager.shared.onCompleted(resultCode: PassFlowResultCode.FAIL.rawValue, isRemoteAccess: false, direction: nil, clubId: nil, clubName: nil)
            
            return QRCodeProcessResult(isValid: false, errorType: .notFound)
        }
        
        // Step 6: Validate QR code content structure
        guard content.valid else {
            // QR code found but has invalid/incomplete configuration
            addToStates(state: .QRCODE_CONTENT_INVALID, data: qrCodeContent)
            LogManager.shared.warn(message: "QR code configuration is invalid or incomplete: \(qrCodeContent)", code: LogCodes.PASSFLOW_EMPTY_QRCODE_CONTENT)
            
            // Complete flow with failure
            DelegateManager.shared.onCompleted(resultCode: PassFlowResultCode.FAIL.rawValue, isRemoteAccess: false, direction: content.qrCode?.d, clubId: content.clubInfo?.i, clubName: content.clubInfo?.n)
            
            return QRCodeProcessResult(isValid: false, errorType: .invalidFormat)
        }
        
        LogManager.shared.info(message: "QR code content validated successfully, id: \(content.qrCode?.i ?? "None"), direction: \(content.qrCode?.d.map { "\($0)" } ?? "None")")
        addToStates(state: .QRCODE_FOUND)
        
        // Store QR data
        setQRData(qrId: content.qrCode?.i, clubId: content.clubInfo?.i)
        
        // Store active content
        self.activeQRCodeContent = content
        self.flowId = UUID()
        
        // Build action list based on trigger type
        buildActionList(qrCodeContent: content)
        
        // Update state and start execution
        self.currentState = .qrProcessed(content)
        executeNextAction()
        
        return QRCodeProcessResult(isValid: true, errorType: nil)
    }
    
    func confirmLocationVerified() {
        guard case .awaitingLocationVerification = currentState else {
            LogManager.shared.warn(message: "confirmLocationVerified called but not awaiting location verification - ignoring")
            return
        }
        
        // Cancel timeout since location was verified in time
        cancelLocationTimeout()
        
        addToStates(state: .RUN_ACTION_LOCATION_VALIDATED)
        
        LogManager.shared.info(message: "Location verified by app, proceeding with remote access")
        
        // Location verified - now execute remote access
        currentState = .executingRemoteAction
        executeRemoteAccess()
    }
    
    func startPassFlow() {
        executeNextAction()
    }
    
    func executeNextAction() {
        LogManager.shared.debug(message: "Executing next action")
        
        if actionList.isEmpty {
            LogManager.shared.error(message: "No actions in queue")
            return
        }
        
        let nextAction = actionList.removeFirst()
        actionCurrent = nextAction
        
        LogManager.shared.info(message: "Current action: \(actionCurrent), Remaining: \(actionList)")
        
        processAction(action: actionCurrent)
    }
    
    func getNextAction() -> String? {
        return actionList.first
    }
    
    // MARK: Private Functions
    
    private func buildActionList(qrCodeContent: QRCodeContent) {
        actionList.removeAll()
        actionCurrent = ""
        
        guard let triggerType = qrCodeContent.qrCode?.t else {
            LogManager.shared.warn(message: "QR code has empty trigger type", code: LogCodes.PASSFLOW_PROCESS_QRCODE_TRIGGERTYPE)
            return
        }
        
        // Check if location verification is needed
        let needLocation = qrCodeContent.qrCode?.v == true
            && qrCodeContent.geoLocation?.la != nil
            && qrCodeContent.geoLocation?.lo != nil
            && qrCodeContent.geoLocation?.r != nil
        
        LogManager.shared.info(message: "QR code trigger type: \(triggerType), needs location: \(needLocation)")
        
        switch triggerType {
        case QRTriggerType.Bluetooth:
            actionList.append("bluetooth")
            break
            
        case QRTriggerType.BluetoothThenRemote:
            actionList.append("bluetooth")
            if needLocation {
                actionList.append("location")
            }
            actionList.append("remoteAccess")
            break
            
        case QRTriggerType.Remote, QRTriggerType.RemoteThenBluetooth:
            if needLocation {
                actionList.append("location")
            }
            actionList.append("remoteAccess")
            if triggerType == QRTriggerType.RemoteThenBluetooth {
                actionList.append("bluetooth")
            }
            break
        }
        
        LogManager.shared.info(message: "Action list built: \(actionList)")
    }
    
    private func processAction(action: String) {
        if action.isEmpty {
            return
        }
        
        switch action {
        case "bluetooth":
            addToStates(state: .PROCESS_ACTION_BLUETOOTH)
            currentState = .executingBluetoothAction
            executeBluetooth()
            break
            
        case "location":
            // Location handled as part of remoteAccess
            executeNextAction()
            break
            
        case "remoteAccess":
            addToStates(state: .PROCESS_ACTION_REMOTE_ACCESS)
            
            // Check if location verification is required for remote access
            if let content = activeQRCodeContent,
               content.qrCode?.v == true,
               let geoLoc = content.geoLocation,
               let lat = geoLoc.la,
               let lon = geoLoc.lo,
               let radius = geoLoc.r {
                // Location required - notify app and wait for confirmation
                let requirement = LocationRequirement(latitude: lat, longitude: lon, radius: radius)
                currentState = .awaitingLocationVerification(requirement)
                addToStates(state: .RUN_ACTION_LOCATION_WAITING)
                
                // Start location verification timeout (configurable, default 30 seconds)
                let timeout = TimeInterval(ConfigurationManager.shared.locationVerificationTimeout())
                LogManager.shared.info(message: "Waiting for location verification (timeout: \(Int(timeout)) seconds)")
                
                locationTimeoutTimer = Timer.scheduledTimer(withTimeInterval: timeout, repeats: false) { [weak self] _ in
                    guard let self = self else { return }
                    
                    // Check if still waiting for location
                    if case .awaitingLocationVerification = self.currentState {
                        LogManager.shared.warn(message: "Location verification timeout (\(Int(timeout))s) - user did not verify location")
                        
                        self.completeFlow(.FAIL_LOCATION_TIMEOUT, isRemoteAccess: true)
                    }
                }
                
                DelegateManager.shared.notifyLocationRequired(requirement: requirement)
            } else {
                // No location required - proceed directly with remote access
                currentState = .executingRemoteAction
                executeRemoteAccess()
            }
            break
            
        default:
            LogManager.shared.error(message: "Unknown action type: \(action)")
        }
    }
    
    /// Bluetooth looks disabled until iOS reports its state for the first time
    private func waitForBluetoothState() {
        LogManager.shared.info(message: "Waiting for the state of Bluetooth")
        isWaitingForBLEState = true
        
        let currentFlowId = flowId
        
        DispatchQueue.main.asyncAfter(deadline: .now() + bleStateTimeout) { [weak self] in
            guard let self = self, self.isWaitingForBLEState, self.flowId == currentFlowId else { return }
            
            LogManager.shared.warn(message: "State of Bluetooth is not reported in time")
            self.isWaitingForBLEState = false
            self.executeBluetooth(needsState: false)
        }
    }
    
    private func executeBluetooth(needsState: Bool = true) {
        guard let content = activeQRCodeContent,
              let terminals = content.terminals,
              !terminals.isEmpty else {
            LogManager.shared.error(message: "Missing required data for Bluetooth execution")
            onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
            return
        }
        
        guard let qrCode = content.qrCode else {
            LogManager.shared.error(message: "QR code data is missing")
            onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
            return
        }
        
        // Validate QR code ID
        guard let qrCodeId = qrCode.i, !qrCodeId.isEmpty else {
            LogManager.shared.warn(message: "QR code ID is empty")
            onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
            return
        }
        
        // Validate direction
        guard let direction = qrCode.d else {
            LogManager.shared.warn(message: "Direction is empty")
            onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
            return
        }
        
        // Validate hardware ID
        guard let hardwareId = qrCode.h, !hardwareId.isEmpty else {
            LogManager.shared.warn(message: "Hardware ID is empty")
            onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
            return
        }
        
        // Validate relay number
        guard let relayNumber = qrCode.r else {
            LogManager.shared.warn(message: "Relay number is empty")
            onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
            return
        }
        
        // Check authorization status without creating CBCentralManager (avoids triggering iOS permission popup)
        if !BluetoothManager.shared.isPermissionDetermined() {
            if actionList.isEmpty {
                // There is nothing to skip to, the app has to ask for the permission
                LogManager.shared.warn(message: "Bluetooth permission not yet requested and there is no other method - completing flow")
                DelegateManager.shared.needPermission(type: .NEED_PERMISSION_BLUETOOTH)
                completeFlow(.FAIL_PERMISSION, isRemoteAccess: false)
            } else {
                LogManager.shared.info(message: "Bluetooth permission not yet requested - skipping BLE silently")
                executeNextAction()
            }
            return
        }

        // Initialize BLE stack now that we know authorization state (lazy init — was previously done at SDK init)
        BluetoothManager.shared.setReady()
        
        if needsState && !BluetoothManager.shared.isStateKnown {
            waitForBluetoothState()
            return
        }

        // Check Bluetooth authorization and enabled state
        let bleState = BluetoothManager.shared.getCurrentState()

        // Check authorization first
        if bleState.needAuthorize {
            LogManager.shared.warn(message: "Bluetooth permission not granted")
            
            // Check configuration: should we continue without BLE, or wait for permission?
            let shouldContinue = ConfigurationManager.shared.continueWithoutBLE()
            let hasNoFallback = actionList.isEmpty
            
            if shouldContinue && !hasNoFallback {
                // Continue to next action (e.g., remote access) without waiting
                // No callback needed - user chose to continue without BLE
                LogManager.shared.info(message: "Bluetooth permission missing and continueWithoutBLE=true - skipping to next action silently")
                
                executeNextAction()
            } else {
                // Wait for user to grant permission - but flow cannot auto-resume
                // User must grant permission and scan QR code again
                addToStates(state: .RUN_ACTION_BLUETOOTH_OFF_WAITING)
                LogManager.shared.warn(message: "Bluetooth permission missing and continueWithoutBLE=false - completing flow, user must grant permission and retry")
                DelegateManager.shared.needPermission(type: .NEED_PERMISSION_BLUETOOTH)
                
                // Complete flow as failed - user needs to grant permission and scan QR again
                completeFlow(.FAIL_PERMISSION, isRemoteAccess: false)
            }
            return
        }
        
        // Check if Bluetooth is powered on
        if !bleState.enabled {
            LogManager.shared.warn(message: "Bluetooth is not enabled")
            
            // Check configuration: should we continue without BLE, or wait?
            let shouldContinue = ConfigurationManager.shared.continueWithoutBLE()
            let hasNoFallback = actionList.isEmpty
            
            if shouldContinue && !hasNoFallback {
                // Continue to next action - skip Bluetooth
                // No callback needed - user chose to continue without BLE
                LogManager.shared.info(message: "Bluetooth disabled and continueWithoutBLE=true - skipping to next action silently")
                
                executeNextAction()
            } else {
                // Wait for user to enable Bluetooth
                addToStates(state: .RUN_ACTION_BLUETOOTH_OFF_WAITING)
                LogManager.shared.warn(message: "Waiting for Bluetooth to be enabled (continueWithoutBLE=\(shouldContinue), hasNoFallback=\(hasNoFallback))")
                isWaitingForBLEEnabled = true
                DelegateManager.shared.needPermission(type: .NEED_ENABLE_BLE)
                // App should show "Please enable Bluetooth" UI
                // When user enables BT, onBleStateChanged callback will be triggered
            }
            return
        }
        
        let memberId = ConfigurationManager.shared.getMemberId()
        let barcodeId = ConfigurationManager.shared.getBarcodeId()
        let language = ConfigurationManager.shared.getLanguage()
        
        var configuration = BLEScanConfiguration(
            devices: terminals,
            userId: memberId,
            userBarcode: barcodeId,
            qrCodeId: qrCodeId,
            direction: direction.rawValue,
            hardwareId: hardwareId,
            relayNumber: relayNumber,
            // Same resolution as the Accept-Language header, so the device and
            // the server answer in the same language
            language: Language.normalized(language)
        )
        
        // Asked before the device is found, so that the member does not wait for it later
        configuration.credentials = MacRequest.bluetoothAccess(qrCodeId: qrCodeId).map { PendingCredentials(request: $0) }
        
        // Create unique session ID for this scan to prevent race conditions
        let sessionId = UUID()
        self.bleScanSessionId = sessionId
        
        // Set up callback to handle Bluetooth results
        BluetoothManager.shared.onConnectionStateChanged = { [weak self] status in
            guard let self = self else { return }
            
            // Guard: Check if this callback is for the current scan session
            guard self.bleScanSessionId == sessionId else {
                LogManager.shared.warn(message: "Ignoring BLE event from old scan session (session mismatch)")
                return
            }
            
            switch status.state {
            case .macPlusStarted:
                // Transfer and result have their own time limits
                self.cancelBLETimeout()
                
            case .connected:
                BluetoothManager.shared.stopScan(disconnect: false) // Don't disconnect - already connected
                
                LogManager.shared.info(message: "Bluetooth connection successful with code: \(status.resultCode ?? "None")")
                self.addToStates(state: .RUN_ACTION_BLUETOOTH_PASS_SUCCEED, data: status.resultCode)
                
                // A path that succeeded owns the result; the other path's code,
                // if any, is discarded
                self.completeFlow(.SUCCESS, isRemoteAccess: false, message: status.message, code: status.resultCode, httpStatus: status.httpStatus)
                
            case .failed, .notFound:
                // Invalidate session FIRST to prevent duplicate terminal events
                self.stopBluetoothAttempt()
                self.onBluetoothFailed(status)
                
            case .connecting:
                LogManager.shared.debug(message: "Bluetooth connecting...")
                addToStates(state: .RUN_ACTION_BLUETOOTH_CONNECTING)
                
            case .disconnected:
                LogManager.shared.debug(message: "Bluetooth disconnected")
            }
        }
        
        // Start scanning timeout timer
        let timeout = ConfigurationManager.shared.bleConnectionTimeout()
        LogManager.shared.info(message: "Starting Bluetooth scan (timeout: \(timeout) seconds)")
        
        bleTimeoutTimer = Timer.scheduledTimer(withTimeInterval: TimeInterval(timeout), repeats: false) { [weak self] _ in
            guard let self = self else { return }
            
            // Guard: Check if timeout is for current scan session
            guard self.bleScanSessionId == sessionId else {
                LogManager.shared.warn(message: "Ignoring BLE timeout from old scan session")
                return
            }
            
            // Timeout reached - no device found
            LogManager.shared.warn(message: "Bluetooth scan timeout (\(timeout)s) - no device found")
            self.addToStates(state: .RUN_ACTION_BLUETOOTH_TIMEOUT)
            
            self.stopBluetoothAttempt()
            
            // Try next action or fail
            self.onAttemptFailed(.notSent, message: nil, isRemoteAccess: false)
        }
        
        BluetoothManager.shared.startScan(configuration: configuration)
    }
    
    // MARK: Helper Methods
    
    private func stopBluetoothAttempt() {
        bleScanSessionId = nil
        cancelBLETimeout()
        BluetoothManager.shared.onConnectionStateChanged = nil
        BluetoothManager.shared.stopScan(disconnect: true)
    }
    
    private func onBluetoothFailed(_ status: DeviceConnectionStatus) {
        let failure = status.failure
        
        LogManager.shared.warn(message: "Bluetooth connection failed: \(failure)")
        
        switch failure {
        case .resultUnknown:
            addToStates(state: .RUN_ACTION_BLUETOOTH_RESULT_UNKNOWN)
        case .credentialsUnavailable:
            addToStates(state: .RUN_ACTION_CREDENTIALS_UNAVAILABLE)
        case .deviceRejected(let code, _):
            addToStates(state: .RUN_ACTION_BLUETOOTH_CONNECTION_FAILED, data: code)
        default:
            addToStates(state: .RUN_ACTION_BLUETOOTH_CONNECTION_FAILED, data: status.message)
        }
        
        onAttemptFailed(failure, message: status.message, isRemoteAccess: false)
    }
    
    /// Continue with the other method or complete the flow
    private func onAttemptFailed(_ failure: AttemptFailure, message: String?, isRemoteAccess: Bool) {
        // The last attempted path owns the code and the status, but a path that
        // produced none must not erase the ones of an earlier path
        lastFailureMessage = message
        
        if failure.code != nil || failure.httpStatus != nil {
            lastAnswer = failure
        }
        
        if !actionList.isEmpty && PassFlowPolicy.canTryOtherMethod(after: failure) {
            LogManager.shared.info(message: "Attempt has failed (\(failure)), trying next action")
            executeNextAction()
            return
        }
        
        LogManager.shared.info(message: "Attempt has failed (\(failure)), flow is completed")
        
        let resultCode = PassFlowPolicy.resultCode(for: failure)
        
        if resultCode == .FAIL {
            completeFlow(resultCode, isRemoteAccess: isRemoteAccess, message: lastFailureMessage, code: lastAnswer?.code, httpStatus: lastAnswer?.httpStatus)
        } else {
            // Code of an earlier attempt would be misleading here
            completeFlow(resultCode, isRemoteAccess: isRemoteAccess, code: failure.code, httpStatus: failure.httpStatus)
        }
    }
    
    private func executeRemoteAccess() {
        guard let qrCodeId = activeQRCodeContent?.qrCode?.i else {
            LogManager.shared.error(message: "Missing required data for remote access")
            // Critical error: Complete flow as failed
            completeFlow(.FAIL, isRemoteAccess: true)
            return
        }
        
        let currentFlowId = flowId
        
        LogManager.shared.info(message: "Executing remote access")
        AccessPointService().remoteOpen(qrCodeId: qrCodeId) { result in
            guard currentFlowId != nil, currentFlowId == self.flowId else {
                LogManager.shared.info(message: "Remote access answer of a previous flow is ignored")
                return
            }
            
            switch result {
            case .success(let response):
                LogManager.shared.info(message: "Remote access successful with code: \(response?.code ?? "None")")
                self.addToStates(state: .RUN_ACTION_REMOTE_ACCESS_PASS_SUCCEED, data: response?.code)
                
                // Only 200 is a success
                self.completeFlow(.SUCCESS, isRemoteAccess: true, code: response?.code, httpStatus: 200)
                
            case .failure(let error):
                self.addToStates(state: self.remoteFailureState(error), data: error.failure.code)
                self.onAttemptFailed(error.failure, message: nil, isRemoteAccess: true)
            }
        }
    }
    
    private func remoteFailureState(_ error: RequestError) -> PassFlowStateCode {
        switch error.failure {
        case .notSent:
            return .RUN_ACTION_REMOTE_ACCESS_NO_NETWORK
        case .credentialsUnavailable:
            return .RUN_ACTION_CREDENTIALS_UNAVAILABLE
        case .resultUnknown:
            return .RUN_ACTION_REMOTE_ACCESS_RESULT_UNKNOWN
        default:
            break
        }
        
        if error.status == 401 {
            return .RUN_ACTION_REMOTE_ACCESS_UNAUTHORIZED
        }
        
        // The same status is used for different results, only the code tells them apart
        switch error.failure.code {
        case "A-3002":
            return .RUN_ACTION_REMOTE_ACCESS_DEVICE_NOT_CONNECTED
        case "A-3003":
            return .RUN_ACTION_REMOTE_ACCESS_DEVICE_TIMEOUT
        default:
            return .RUN_ACTION_REMOTE_ACCESS_REQUEST_FAILED
        }
    }
    
}
