package com.armongate.mobilepasssdk.manager;

import android.os.Handler;
import android.os.Looper;

import com.armongate.mobilepasssdk.constant.NeedPermissionType;
import com.armongate.mobilepasssdk.constant.PassFlowResultCode;
import com.armongate.mobilepasssdk.constant.PassFlowStateCode;
import com.armongate.mobilepasssdk.constant.QRTriggerType;
import com.armongate.mobilepasssdk.delegate.BluetoothManagerDelegate;
import com.armongate.mobilepasssdk.enums.Language;
import com.armongate.mobilepasssdk.enums.QRCodeErrorType;
import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.flow.PassFlowPolicy;
import com.armongate.mobilepasssdk.model.BLEScanConfiguration;
import com.armongate.mobilepasssdk.model.DeviceCapability;
import com.armongate.mobilepasssdk.model.DeviceConnectionStatus;
import com.armongate.mobilepasssdk.model.LocationRequirement;
import com.armongate.mobilepasssdk.model.MobilePassRequest;
import com.armongate.mobilepasssdk.model.PassFlowState;
import com.armongate.mobilepasssdk.model.QRCodeContent;
import com.armongate.mobilepasssdk.model.QRCodeProcessResult;
import com.armongate.mobilepasssdk.model.RequestError;
import com.armongate.mobilepasssdk.model.response.ResponseAccessPointListQRCode;
import com.armongate.mobilepasssdk.model.response.ResponseMessage;
import com.armongate.mobilepasssdk.service.AccessPointService;
import com.armongate.mobilepasssdk.service.BaseService;
import com.armongate.mobilepasssdk.service.MacRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Headless pass flow manager
 * Manages the entire pass flow logic without UI
 */
public class PassFlowManager {

    // Singleton
    private static PassFlowManager instance = null;

    private PassFlowManager() {
        this.ignore = new ArrayList<>();

        // All state codes are now user-facing - no ignore list needed

        setupBluetoothStateListener();
    }

    public static PassFlowManager getInstance() {
        if (instance == null) {
            instance = new PassFlowManager();
        }

        return instance;
    }

    // Fields
    private List<PassFlowState> states = new ArrayList<>();
    private List<PassFlowState> logStates = new ArrayList<>();
    private String lastQRCodeId = null;
    private String lastClubId = null;
    private List<Integer> ignore = new ArrayList<>();

    // State machine fields
    private QRCodeContent activeQRCodeContent = null;
    private List<String> actionList = new ArrayList<>();
    private String actionCurrent = "";
    private Handler bleTimeoutHandler = null;
    private Handler locationTimeoutHandler = null;
    private String bleScanSessionId = null;
    private String flowId = null; // Changes with every flow, late answers of the previous ones are ignored
    private boolean isWaitingForBLEEnabled = false;
    private boolean isWaitingForLocationVerification = false;
    private boolean lastBleEnabledState = false;
    private String lastFailureMessage = null; // Store failure message from BLE or remote access
    private AttemptFailure lastAnswer = null; // Last failure that has a code or an HTTP status

    // Setup
    private void setupBluetoothStateListener() {
        // Initialize with current state
        lastBleEnabledState = BluetoothManager.getInstance().getCurrentState().enabled;
    }

    private Integer getActiveDirection() {
        return activeQRCodeContent != null && activeQRCodeContent.qrCode != null ? activeQRCodeContent.qrCode.d : null;
    }

    private String getActiveClubId() {
        return activeQRCodeContent != null && activeQRCodeContent.clubInfo != null ? activeQRCodeContent.clubInfo.i : null;
    }

    private String getActiveClubName() {
        return activeQRCodeContent != null && activeQRCodeContent.clubInfo != null ? activeQRCodeContent.clubInfo.n : null;
    }

    // Public Functions
    public void clearStates() {
        states.clear();
        logStates.clear();

        this.lastClubId = null;
        this.lastQRCodeId = null;
        this.activeQRCodeContent = null;
        this.actionList.clear();
        this.actionCurrent = "";
        this.lastFailureMessage = null;
        this.lastAnswer = null;

        closeFlow();
    }

    public void cancelFlow() {
        // Stop any active Bluetooth scan/connection
        BluetoothManager.getInstance().stopScan(true);
        
        LogManager.getInstance().info("Pass flow cancelled by app");
        
        // Capture current state info before clearing
        boolean isRemote = actionCurrent != null && actionCurrent.equals("remoteAccess");
        Integer direction = getActiveDirection();
        String clubId = getActiveClubId();
        String clubName = getActiveClubName();
        
        // Clear all states and reset flow (also cancels timeouts)
        clearStates();
        
        // Notify delegate that flow was cancelled (with preserved info)
        DelegateManager.getInstance().onCompleted(
            PassFlowResultCode.CANCEL,
            isRemote,
            direction,
            clubId,
            clubName
        );
    }

    /** Nothing that belongs to the current flow can change the result after this point */
    private void closeFlow() {
        cancelBLETimeout();
        cancelLocationTimeout();

        flowId = null;
        bleScanSessionId = null;
        isWaitingForBLEEnabled = false;
        isWaitingForLocationVerification = false;
        BluetoothManager.getInstance().delegate = null;
    }

    private void completeFlow(int resultCode, boolean isRemoteAccess, String message, String code, Integer httpStatus) {
        LogManager.getInstance().info("Pass flow is completed, result: " + resultCode + ", method: " + (isRemoteAccess ? "Remote" : "Bluetooth")
                + ", code: " + (code != null ? code : "None") + ", status: " + (httpStatus != null ? httpStatus : "None"));

        closeFlow();

        DelegateManager.getInstance().onCompleted(
                resultCode,
                isRemoteAccess,
                getActiveDirection(),
                getActiveClubId(),
                getActiveClubName(),
                message,
                code,
                httpStatus
        );
    }

    private void cancelBLETimeout() {
        if (bleTimeoutHandler != null) {
            bleTimeoutHandler.removeCallbacksAndMessages(null);
            bleTimeoutHandler = null;
        }
    }

    private void cancelLocationTimeout() {
        if (locationTimeoutHandler != null) {
            locationTimeoutHandler.removeCallbacksAndMessages(null);
            locationTimeoutHandler = null;
        }
    }

    public List<PassFlowState> getStates() {
        return this.states;
    }
    
    public List<PassFlowState> getLogStates() {
        return this.logStates;
    }

    public String getLastClubId() {
        return lastClubId;
    }

    public String getLastQRCodeId() {
        return lastQRCodeId;
    }

    public void addToStates(Integer state) {
        this.addToStates(state, null);
    }

    public void addToStates(Integer state, String data) {
        // Prevent duplicate SCAN_QRCODE_NO_MATCH states
            if (state == PassFlowStateCode.QRCODE_NO_MATCH) {
                boolean alreadyAdded = false;

                for (PassFlowState stateItem : this.states) {
                    if (stateItem.getState() == PassFlowStateCode.QRCODE_NO_MATCH) {
                        alreadyAdded = true;
                        break;
                    }
                }

                if (alreadyAdded) {
                    LogManager.getInstance().info("No match QR Code state has been added before");
                } else {
                    this.states.add(new PassFlowState(state, data));
                }
            } else {
                this.states.add(new PassFlowState(state, data));
        }

        this.logStates.add(new PassFlowState(state, data, new Date()));
        
        // Notify delegate of state change
        DelegateManager.getInstance().notifyStateChanged(state, data);
    }

    public void setQRData(String qrId, String clubId) {
        this.lastQRCodeId = qrId;
        this.lastClubId = clubId;
    }

    /**
     * Process QR code data and start flow
     *
     * @param data QR code string
     * @return QRCodeProcessResult with validation status
     */
    public QRCodeProcessResult processQRCode(String data) {
        LogManager.getInstance().info("Processing QR code data");

        // 0. Add current states
        if (!ConfigurationManager.getInstance().isMemberIdValid()) {
            addToStates(PassFlowStateCode.DATA_INVALID_MEMBER_ID);
        }

        addToStates(ConfigurationManager.getInstance().getQRCodeListState(), "QR Codes Count: " + ConfigurationManager.getInstance().getQRCodesCount());

        // 1. Check format - basic validation
        if (data == null || data.isEmpty()) {
            addToStates(PassFlowStateCode.QRCODE_INVALID_FORMAT, "Empty QR code");
            LogManager.getInstance().warn("QR code data is empty", null);
            
            // Complete flow with failure
            DelegateManager.getInstance().onCompleted(PassFlowResultCode.FAIL, false, null, null, null);
            
            return new QRCodeProcessResult(false, QRCodeErrorType.INVALID_FORMAT);
        }

        // 2. Validate QR code format with regex
        String pattern = "https://(app|sdk)\\.armongate\\.com/(rq|bd|o|s)/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(/[0-2])?$";
        java.util.regex.Pattern regex = java.util.regex.Pattern.compile(pattern, java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher matcher = regex.matcher(data);

        if (!matcher.matches()) {
            // Any code can be scanned, its content does not belong to logs or analytics
            addToStates(PassFlowStateCode.QRCODE_INVALID_FORMAT);
            LogManager.getInstance().warn("QR code has invalid format", null);
            
            // Complete flow with failure
            DelegateManager.getInstance().onCompleted(PassFlowResultCode.FAIL, false, null, null, null);
            
            return new QRCodeProcessResult(false, QRCodeErrorType.INVALID_FORMAT);
        }

        // 3. Extract QR code content parts from URL
        String prefix = matcher.group(2);
        String uuid = matcher.group(3);
        String direction = matcher.group(4);

        String qrCodeContent = prefix + "/" + uuid + (direction != null ? direction : "");
        LogManager.getInstance().debug("Extracted QR code content: " + qrCodeContent);

        // 4. Check if exists in authorized list
        QRCodeContent content = ConfigurationManager.getInstance().getQRCodeContent(qrCodeContent);

        if (content == null) {
            addToStates(PassFlowStateCode.QRCODE_NO_MATCH, qrCodeContent);
            LogManager.getInstance().warn("QR code not found in authorized list: " + qrCodeContent, PassFlowStateCode.QRCODE_NO_MATCH);
            
            // Complete flow with failure
            DelegateManager.getInstance().onCompleted(PassFlowResultCode.FAIL, false, null, null, null);
            
            return new QRCodeProcessResult(false, QRCodeErrorType.NOT_FOUND);
        }
        
        // 5. Validate QR code content structure
        if (!content.valid) {
            addToStates(PassFlowStateCode.QRCODE_CONTENT_INVALID, qrCodeContent);
            LogManager.getInstance().warn("QR code configuration is invalid or incomplete: " + qrCodeContent, null);
            
            // Complete flow with failure
            DelegateManager.getInstance().onCompleted(
                PassFlowResultCode.FAIL, 
                false,
                content.qrCode != null ? content.qrCode.d : null,
                content.clubInfo != null ? content.clubInfo.i : null,
                content.clubInfo != null ? content.clubInfo.n : null
            );
            
            return new QRCodeProcessResult(false, QRCodeErrorType.INVALID_FORMAT);
        }

        LogManager.getInstance().info("QR code content validated successfully, id: " + content.qrCode.i + ", direction: " + content.qrCode.d);
        addToStates(PassFlowStateCode.QRCODE_FOUND);

        setQRData(content.qrCode != null ? content.qrCode.i : null,
                  content.clubInfo != null ? content.clubInfo.i : null);

        buildActionList(content);

        this.activeQRCodeContent = content;
        this.flowId = UUID.randomUUID().toString();

        executeNextAction();

        return new QRCodeProcessResult(true, null);
    }

    /**
     * Confirm location has been verified by app
     */
    public void confirmLocationVerified() {
        if (!isWaitingForLocationVerification) {
            LogManager.getInstance().warn("confirmLocationVerified called but not awaiting location verification - ignoring", null);
            return;
        }

        // Cancel timeout since location was verified in time
        cancelLocationTimeout();
        
        isWaitingForLocationVerification = false;
        addToStates(PassFlowStateCode.RUN_ACTION_LOCATION_VALIDATED);
        LogManager.getInstance().info("Location verified by app, proceeding with remote access");

        executeRemoteAccess();
    }

    /**
     * Build action list based on QR trigger type
     */
    private void buildActionList(QRCodeContent content) {
        actionList.clear();
        actionCurrent = "";

        if (content.qrCode == null || content.qrCode.t == null) {
            LogManager.getInstance().error("QR code trigger type is empty", null);
            return;
        }

        boolean needLocation = content.qrCode.v != null && content.qrCode.v
                && content.geoLocation != null
                && content.geoLocation.la != null
                && content.geoLocation.lo != null
                && content.geoLocation.r != null;

        LogManager.getInstance().info("QR code trigger type: " + content.qrCode.t + ", needs location: " + needLocation);

        switch (content.qrCode.t) {
            case QRTriggerType.Bluetooth:
                actionList.add("bluetooth");
                break;

            case QRTriggerType.BluetoothThenRemote:
                actionList.add("bluetooth");
                if (needLocation) {
                    actionList.add("location");
                }
                actionList.add("remoteAccess");
                break;

            case QRTriggerType.Remote:
            case QRTriggerType.RemoteThenBluetooth:
                if (needLocation) {
                    actionList.add("location");
                }
                actionList.add("remoteAccess");
                if (content.qrCode.t == QRTriggerType.RemoteThenBluetooth) {
                    actionList.add("bluetooth");
                }
                break;

            default:
                LogManager.getInstance().error("Unknown trigger type", null);
                break;
        }

        LogManager.getInstance().info("Action list built: " + actionList.toString());
    }

    /**
     * Execute next action in queue
     */
    private void executeNextAction() {
        LogManager.getInstance().debug("Executing next action");

        if (actionList.isEmpty()) {
            LogManager.getInstance().error("No actions in queue", null);
            return;
        }

        actionCurrent = actionList.remove(0);

        LogManager.getInstance().info("Current action: " + actionCurrent + ", Remaining: " + actionList);

        processAction(actionCurrent);
    }

    /**
     * Process current action
     */
    private void processAction(String action) {
        if (action == null || action.isEmpty()) {
            return;
        }

        switch (action) {
            case "bluetooth":
                addToStates(PassFlowStateCode.PROCESS_ACTION_BLUETOOTH);
                executeBluetooth();
                break;

            case "remoteAccess":
                addToStates(PassFlowStateCode.PROCESS_ACTION_REMOTE_ACCESS);
                // Check if location verification required for remote access
                if (activeQRCodeContent != null
                        && activeQRCodeContent.qrCode != null
                        && activeQRCodeContent.qrCode.v != null
                        && activeQRCodeContent.qrCode.v
                        && activeQRCodeContent.geoLocation != null
                        && activeQRCodeContent.geoLocation.la != null
                        && activeQRCodeContent.geoLocation.lo != null
                        && activeQRCodeContent.geoLocation.r != null) {
                    // Location required - notify app
                    LocationRequirement requirement = new LocationRequirement(
                            activeQRCodeContent.geoLocation.la,
                            activeQRCodeContent.geoLocation.lo,
                            activeQRCodeContent.geoLocation.r
                    );
                    addToStates(PassFlowStateCode.RUN_ACTION_LOCATION_WAITING);
                    isWaitingForLocationVerification = true;
                    
                    // Start location verification timeout (configurable, default 30 seconds)
                    final int timeout = ConfigurationManager.getInstance().getLocationVerificationTimeout();
                    LogManager.getInstance().info("Waiting for location verification (timeout: " + timeout + " seconds)");
                    
                    locationTimeoutHandler = new Handler(Looper.getMainLooper());
                    locationTimeoutHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (isWaitingForLocationVerification) {
                                LogManager.getInstance().warn("Location verification timeout (" + timeout + "s) - user did not verify location", null);
                                completeFlow(PassFlowResultCode.FAIL_LOCATION_TIMEOUT, true, null, null, null);
                            }
                        }
                    }, timeout * 1000L);
                    
                    DelegateManager.getInstance().notifyLocationRequired(requirement);
                } else {
                    // No location required - proceed directly
                    executeRemoteAccess();
                }
                break;

            case "location":
                // Location handled as part of remoteAccess
                executeNextAction();
                break;

            default:
                LogManager.getInstance().error("Unknown action type: " + action, null);
                break;
        }
    }

    /**
     * Execute Bluetooth action
     */
    private void executeBluetooth() {
        if (activeQRCodeContent == null
                || activeQRCodeContent.terminals == null
                || activeQRCodeContent.qrCode == null) {
            LogManager.getInstance().error("Missing required data for Bluetooth execution", null);
            // Critical error: Complete flow as failed
            completeFlow(PassFlowResultCode.FAIL, false, null, null, null);
            return;
        }

        ResponseAccessPointListQRCode qrCode = activeQRCodeContent.qrCode;

        if (qrCode.i == null || qrCode.i.isEmpty()) {
            LogManager.getInstance().warn("QR code ID is empty", null);
            onAttemptFailed(AttemptFailure.notSent(), null, false);
            return;
        }

        if (qrCode.d == null) {
            LogManager.getInstance().warn("Direction is empty", null);
            onAttemptFailed(AttemptFailure.notSent(), null, false);
            return;
        }

        if (qrCode.h == null || qrCode.h.isEmpty()) {
            LogManager.getInstance().warn("Hardware ID is empty", null);
            onAttemptFailed(AttemptFailure.notSent(), null, false);
            return;
        }

        if (qrCode.r == null) {
            LogManager.getInstance().warn("Relay number is empty", null);
            onAttemptFailed(AttemptFailure.notSent(), null, false);
            return;
        }

        // Check Bluetooth authorization and enabled state
        DeviceCapability bleState = BluetoothManager.getInstance().getCurrentState();

        // Check authorization first (includes BLE permissions and location permission for Android 11-)
        if (bleState.needAuthorize) {
            LogManager.getInstance().warn("Bluetooth or location permission not granted", null);
            
            // Check configuration: should we continue without BLE, or wait for permission?
            boolean shouldContinue = ConfigurationManager.getInstance().continueWithoutBLE();
            boolean hasNoFallback = actionList.isEmpty();
            
            if (shouldContinue && !hasNoFallback) {
                // Continue to next action (e.g., remote access) without waiting
                // No callback needed - user chose to continue without BLE
                LogManager.getInstance().info("BLE permission missing and continueWithoutBLE=true - skipping to next action silently");
                onAttemptFailed(AttemptFailure.notSent(), null, false);
            } else {
                // Wait for user to grant permission - but flow cannot auto-resume
                // User must grant permission and scan QR code again
                addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_OFF_WAITING);
                LogManager.getInstance().warn("BLE permission missing and continueWithoutBLE=false - completing flow, user must grant permission and retry", PassFlowStateCode.RUN_ACTION_BLUETOOTH_OFF_WAITING);
                DelegateManager.getInstance().needPermission(NeedPermissionType.NEED_PERMISSION_BLUETOOTH);
                
                // Complete flow as failed - user needs to grant permission and scan QR again
                completeFlow(PassFlowResultCode.FAIL_PERMISSION, false, null, null, null);
            }
            return;
        }

        // Check if Bluetooth is powered on
        if (!bleState.enabled) {
            LogManager.getInstance().warn("Bluetooth is not enabled", null);

            // Check configuration: should we continue without BLE, or wait?
            boolean shouldContinue = ConfigurationManager.getInstance().continueWithoutBLE();
            boolean hasNoFallback = actionList.isEmpty();

            if (shouldContinue && !hasNoFallback) {
                // Continue to next action - skip Bluetooth
                // No callback needed - user chose to continue without BLE
                LogManager.getInstance().info("Bluetooth disabled and continueWithoutBLE=true - skipping to next action silently");
                onAttemptFailed(AttemptFailure.notSent(), null, false);
            } else {
                // Wait for user to enable Bluetooth
                addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_OFF_WAITING);
                LogManager.getInstance().warn("Waiting for Bluetooth to be enabled (continueWithoutBLE=" + shouldContinue + ", hasNoFallback=" + hasNoFallback + ")", PassFlowStateCode.RUN_ACTION_BLUETOOTH_OFF_WAITING);
                isWaitingForBLEEnabled = true;
                lastBleEnabledState = false;
                // Without a listener the flow would not continue when the user turns Bluetooth on
                BluetoothManager.getInstance().delegate = new BluetoothManagerDelegate() {
                    @Override
                    public void onConnectionStateChanged(DeviceConnectionStatus status) { }

                    @Override
                    public void onBLEStateChanged(DeviceCapability state) {
                        handleBLEStateChange(state);
                    }
                };
                DelegateManager.getInstance().needPermission(NeedPermissionType.NEED_ENABLE_BLE);
                // App should show "Please enable Bluetooth" UI
            }
            return;
        }

        // Bluetooth is ready - start scan
        String memberId = ConfigurationManager.getInstance().getMemberId();
        String barcodeId = ConfigurationManager.getInstance().getBarcodeId();
        // Same resolution as the accept-language header, so the device and the
        // server answer in the same language
        Language language = Language.normalized(ConfigurationManager.getInstance().getLanguage());

        BLEScanConfiguration config = new BLEScanConfiguration(
                Arrays.asList(activeQRCodeContent.terminals),
                memberId,
                barcodeId,
                qrCode.i,
                qrCode.h,
                qrCode.d,
                qrCode.r,
                language
        );

        // Asked before the device is found, so that the member does not wait for it later
        MobilePassRequest accessRequest = MacRequest.bluetoothAccess(qrCode.i);
        config.credentials = accessRequest != null ? new PendingCredentials(accessRequest) : null;

        // Create unique session ID for this scan to prevent race conditions
        final String sessionId = UUID.randomUUID().toString();
        this.bleScanSessionId = sessionId;

        // Set up callback to handle Bluetooth results
        BluetoothManager.getInstance().delegate = new BluetoothManagerDelegate() {
            @Override
            public void onConnectionStateChanged(DeviceConnectionStatus status) {
                // Guard: Check if this callback is for the current scan session
                if (!sessionId.equals(bleScanSessionId)) {
                    LogManager.getInstance().warn("Ignoring BLE event from old scan session (session mismatch)", null);
                    return;
                }

                switch (status.state) {
                    case MAC_PLUS_STARTED:
                        // Transfer and result have their own time limits
                        cancelBLETimeout();
                        break;

                    case CONNECTED:
                        BluetoothManager.getInstance().stopScan(false); // Don't disconnect - already connected

                        LogManager.getInstance().info("Bluetooth connection successful with code: " + (status.resultCode != null ? status.resultCode : "None"));
                        addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_PASS_SUCCEED, status.resultCode);

                        // A path that succeeded owns the result; the other path's
                        // code, if any, is discarded
                        completeFlow(PassFlowResultCode.SUCCESS, false, status.message, status.resultCode, status.httpStatus);
                        break;

                    case FAILED:
                    case NOT_FOUND:
                        // Invalidate session FIRST to prevent duplicate terminal events
                        stopBluetoothAttempt();
                        onBluetoothFailed(status);
                        break;

                    case CONNECTING:
                        LogManager.getInstance().debug("Bluetooth connecting...");
                        addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_CONNECTING);
                        break;

                    case DISCONNECTED:
                        LogManager.getInstance().debug("Bluetooth disconnected");
                        break;
                }
            }

            @Override
            public void onBLEStateChanged(DeviceCapability state) {
                // Handle BLE state changes while waiting
                handleBLEStateChange(state);
            }
        };

        // Start scanning timeout timer
        int timeout = ConfigurationManager.getInstance().getBLEConnectionTimeout();
        LogManager.getInstance().info("Starting Bluetooth scan (timeout: " + timeout + " seconds)");

        bleTimeoutHandler = new Handler(Looper.getMainLooper());
        bleTimeoutHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                // Guard: Check if timeout is for current scan session
                if (!sessionId.equals(bleScanSessionId)) {
                    LogManager.getInstance().warn("Ignoring BLE timeout from old scan session", PassFlowStateCode.RUN_ACTION_BLUETOOTH_TIMEOUT);
                    return;
                }

                // Timeout reached - no device found
                LogManager.getInstance().warn("Bluetooth scan timeout (" + timeout + "s) - no device found", PassFlowStateCode.RUN_ACTION_BLUETOOTH_TIMEOUT);
                addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_TIMEOUT);

                stopBluetoothAttempt();

                // Try next action if available
                onAttemptFailed(AttemptFailure.notSent(), null, false);
            }
        }, timeout * 1000L);

        BluetoothManager.getInstance().startScan(config);
    }

    private void stopBluetoothAttempt() {
        bleScanSessionId = null;
        cancelBLETimeout();
        BluetoothManager.getInstance().delegate = null;
        BluetoothManager.getInstance().stopScan(true);
    }

    private void onBluetoothFailed(DeviceConnectionStatus status) {
        AttemptFailure failure = status.failure;

        LogManager.getInstance().warn("Bluetooth connection failed: " + failure.kind + " (code: " + (failure.code != null ? failure.code : "None") + ")", PassFlowStateCode.RUN_ACTION_BLUETOOTH_CONNECTION_FAILED);

        switch (failure.kind) {
            case RESULT_UNKNOWN:
                addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_RESULT_UNKNOWN);
                break;
            case CREDENTIALS_UNAVAILABLE:
                addToStates(PassFlowStateCode.RUN_ACTION_CREDENTIALS_UNAVAILABLE);
                break;
            case DEVICE_REJECTED:
                addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_CONNECTION_FAILED, failure.code);
                break;
            default:
                addToStates(PassFlowStateCode.RUN_ACTION_BLUETOOTH_CONNECTION_FAILED, status.message);
                break;
        }

        onAttemptFailed(failure, status.message, false);
    }

    /**
     * Continue with the other method or complete the flow
     */
    private void onAttemptFailed(AttemptFailure failure, String message, boolean isRemoteAccess) {
        // The last attempted path owns the code and the status, but a path that
        // produced none must not erase the ones of an earlier path
        lastFailureMessage = message;

        if (failure.code != null || failure.httpStatus != null) {
            lastAnswer = failure;
        }

        if (!actionList.isEmpty() && PassFlowPolicy.canTryOtherMethod(failure)) {
            LogManager.getInstance().info("Attempt has failed (" + failure.kind + "), trying next action");
            executeNextAction();
            return;
        }

        LogManager.getInstance().info("Attempt has failed (" + failure.kind + "), flow is completed");

        int resultCode = PassFlowPolicy.resultCode(failure);

        if (resultCode == PassFlowResultCode.FAIL) {
            completeFlow(resultCode, isRemoteAccess, lastFailureMessage,
                    lastAnswer != null ? lastAnswer.code : null, lastAnswer != null ? lastAnswer.httpStatus : null);
        } else {
            // Code of an earlier attempt would be misleading here
            completeFlow(resultCode, isRemoteAccess, null, failure.code, failure.httpStatus);
        }
    }

    /**
     * Handle Bluetooth state changes
     */
    private void handleBLEStateChange(DeviceCapability state) {
        // Only trigger if state changed from OFF to ON while waiting
        boolean stateChangedToEnabled = !lastBleEnabledState && state.enabled;

        if (isWaitingForBLEEnabled && stateChangedToEnabled) {
            LogManager.getInstance().info("Bluetooth state changed from OFF to ON - retrying execution");
            isWaitingForBLEEnabled = false;
            executeBluetooth();
        }

        // Always update last state
        lastBleEnabledState = state.enabled;
    }

    /**
     * Execute remote access action
     */
    private void executeRemoteAccess() {
        if (activeQRCodeContent == null
                || activeQRCodeContent.qrCode == null
                || activeQRCodeContent.qrCode.i == null
                || activeQRCodeContent.qrCode.i.isEmpty()) {
            LogManager.getInstance().error("Missing required data for remote access", null);
            // Critical error: Complete flow as failed
            completeFlow(PassFlowResultCode.FAIL, true, null, null, null);
            return;
        }

        final String currentFlowId = flowId;

        new AccessPointService().remoteOpen(activeQRCodeContent.qrCode.i, new BaseService.ServiceResultListener<ResponseMessage>() {
            @Override
            public void onCompleted(ResponseMessage result) {
                if (currentFlowId == null || !currentFlowId.equals(flowId)) {
                    LogManager.getInstance().info("Remote access answer of a previous flow is ignored");
                    return;
                }

                String resultCode = result != null ? result.code : null;

                LogManager.getInstance().info("Remote access successful with code: " + (resultCode != null ? resultCode : "None"));
                addToStates(PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_PASS_SUCCEED, resultCode);

                // Only 200 is a success
                completeFlow(PassFlowResultCode.SUCCESS, true, null, resultCode, 200);
            }

            @Override
            public void onError(RequestError error) {
                if (currentFlowId == null || !currentFlowId.equals(flowId)) {
                    LogManager.getInstance().info("Remote access answer of a previous flow is ignored");
                    return;
                }

                addToStates(remoteFailureState(error), error.failure.code);
                onAttemptFailed(error.failure, null, true);
            }
        });
    }

    private int remoteFailureState(RequestError error) {
        switch (error.failure.kind) {
            case NOT_SENT:
                return PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_NO_NETWORK;
            case CREDENTIALS_UNAVAILABLE:
                return PassFlowStateCode.RUN_ACTION_CREDENTIALS_UNAVAILABLE;
            case RESULT_UNKNOWN:
                return PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_RESULT_UNKNOWN;
            default:
                break;
        }

        if (error.httpStatus == 401) {
            return PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_UNAUTHORIZED;
        }

        // The same status is used for different results, only the code tells them apart
        if ("A-3002".equals(error.failure.code)) {
            return PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_DEVICE_NOT_CONNECTED;
        } else if ("A-3003".equals(error.failure.code)) {
            return PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_DEVICE_TIMEOUT;
        }

        return PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_REQUEST_FAILED;
    }
}
