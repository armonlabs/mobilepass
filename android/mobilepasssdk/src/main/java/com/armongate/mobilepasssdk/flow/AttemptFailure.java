package com.armongate.mobilepasssdk.flow;

import androidx.annotation.Nullable;

/** Why a single pass attempt, over Bluetooth or remote, did not open the door */
public final class AttemptFailure {

    public enum Kind {
        /** The request certainly was not processed: device not found, no connection, message not completed */
        NOT_SENT,
        /** The app did not provide a usable token and signature, nothing was sent */
        CREDENTIALS_UNAVAILABLE,
        /** The request was handed over but there is no answer, the door may have been opened */
        RESULT_UNKNOWN,
        /** Answer of the server */
        SERVER_REJECTED,
        /** Answer of a device that uses the Mac+ flow */
        DEVICE_REJECTED,
        /** Answer of a device that uses the previous flow */
        LEGACY_DEVICE_REJECTED
    }

    public final Kind               kind;
    public final @Nullable String   code;
    /** Status of the answer of Mac+, null when there is none */
    public final @Nullable Integer  httpStatus;
    /** Only from devices that use the previous flow */
    public final @Nullable Integer  reason;

    private AttemptFailure(Kind kind, @Nullable String code, @Nullable Integer httpStatus, @Nullable Integer reason) {
        this.kind       = kind;
        this.code       = code;
        this.httpStatus = httpStatus;
        this.reason     = reason;
    }

    public static AttemptFailure notSent() {
        return new AttemptFailure(Kind.NOT_SENT, null, null, null);
    }

    public static AttemptFailure credentialsUnavailable() {
        return new AttemptFailure(Kind.CREDENTIALS_UNAVAILABLE, null, null, null);
    }

    public static AttemptFailure resultUnknown(@Nullable String code, @Nullable Integer httpStatus) {
        return new AttemptFailure(Kind.RESULT_UNKNOWN, code, httpStatus, null);
    }

    public static AttemptFailure serverRejected(@Nullable String code, int httpStatus) {
        return new AttemptFailure(Kind.SERVER_REJECTED, code, httpStatus, null);
    }

    public static AttemptFailure deviceRejected(@Nullable String code, @Nullable Integer httpStatus) {
        return new AttemptFailure(Kind.DEVICE_REJECTED, code, httpStatus, null);
    }

    public static AttemptFailure legacyDeviceRejected(@Nullable String code, @Nullable Integer reason) {
        return new AttemptFailure(Kind.LEGACY_DEVICE_REJECTED, code, null, reason);
    }
}
