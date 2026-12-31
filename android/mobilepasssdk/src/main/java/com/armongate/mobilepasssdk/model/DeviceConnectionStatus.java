package com.armongate.mobilepasssdk.model;

import com.armongate.mobilepasssdk.flow.AttemptFailure;

public class DeviceConnectionStatus {

    public enum ConnectionState {
        CONNECTING,
        /** Device uses the Mac+ flow, its own time limits apply from now on */
        MAC_PLUS_STARTED,
        CONNECTED,
        FAILED,
        DISCONNECTED,
        NOT_FOUND
    }

    public String           id;
    public ConnectionState  state;
    public Integer          failReason;
    /**
     * Displayable text sent by the device.
     *
     * Present on rejections; on success only once the firmware sends one, which
     * is why it is not named after failure. May be truncated when the packet does
     * not fit the negotiated MTU - the result code never is.
     */
    public String           message;
    /**
     * Result code sent by the device, e.g. A-1001, B-2, C-1234
     *
     * Null for firmware that does not support result codes, which is expected to
     * be the common case for a while. failReason stays the only signal there.
     */
    public String           resultCode;

    /** Status of the answer of Mac+, only from a device that uses the Mac+ flow */
    public Integer          httpStatus;

    /** What the failure means for the rest of the flow, set only with FAILED and NOT_FOUND */
    public AttemptFailure   failure;

    public DeviceConnectionStatus(String id, ConnectionState state, Integer failReason, String message) {
        this(id, state, failReason, message, null);
    }

    public DeviceConnectionStatus(String id, ConnectionState state, Integer failReason, String message, String resultCode) {
        this.id             = id;
        this.state          = state;
        this.failReason     = failReason;
        this.message        = message;
        this.resultCode     = resultCode;

        if (state == ConnectionState.FAILED || state == ConnectionState.NOT_FOUND) {
            // Without an answer from the device nothing has been processed
            this.failure = failReason != null || resultCode != null
                    ? AttemptFailure.legacyDeviceRejected(resultCode, failReason)
                    : AttemptFailure.notSent();
        }
    }

    public static DeviceConnectionStatus macPlusSucceeded(String id, String code, Integer httpStatus) {
        DeviceConnectionStatus status = new DeviceConnectionStatus(id, ConnectionState.CONNECTED, null, null, code);
        status.httpStatus = httpStatus;
        return status;
    }

    public static DeviceConnectionStatus macPlusFailed(String id, AttemptFailure failure) {
        DeviceConnectionStatus status = new DeviceConnectionStatus(id, ConnectionState.FAILED, null, null, failure.code);
        status.httpStatus   = failure.httpStatus;
        status.failure      = failure;
        return status;
    }

}
