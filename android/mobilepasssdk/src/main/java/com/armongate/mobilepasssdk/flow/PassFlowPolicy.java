package com.armongate.mobilepasssdk.flow;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.constant.BLEFailCode;
import com.armongate.mobilepasssdk.constant.PassFlowResultCode;

/** Single place that decides what happens after a failed attempt */
public final class PassFlowPolicy {

    private static final String CODE_REQUEST_NOT_ACCEPTED  = "A-4001";
    /** The device could not connect to Mac+, its request was not sent */
    private static final String CODE_MAC_NOT_CONNECTED     = "A-5006";
    private static final int    HTTP_BAD_REQUEST           = 400;

    private PassFlowPolicy() { }

    /**
     * The other method is tried only when the first attempt certainly had no
     * effect. Otherwise the member could be charged for a second visit or a
     * rejection could be bypassed. Unknown codes are not retried.
     */
    public static boolean canTryOtherMethod(AttemptFailure failure) {
        switch (failure.kind) {
            case NOT_SENT:
            case CREDENTIALS_UNAVAILABLE:
                return true;
            case DEVICE_REJECTED:
                // Message or token was not accepted, the next attempt carries new ones
                return CODE_REQUEST_NOT_ACCEPTED.equals(failure.code)
                        || CODE_MAC_NOT_CONNECTED.equals(failure.code)
                        || (failure.httpStatus != null && failure.httpStatus == HTTP_BAD_REQUEST);
            case LEGACY_DEVICE_REJECTED:
                return !isLegacyRejection(failure.code, failure.reason);
            case SERVER_REJECTED:
                // A-3002, A-4002 and A-6001 could be added for 503 once Mac+ confirms
                // that the visit is cancelled before the answer
            case RESULT_UNKNOWN:
            default:
                return false;
        }
    }

    public static int resultCode(AttemptFailure failure) {
        switch (failure.kind) {
            case RESULT_UNKNOWN:
                return PassFlowResultCode.FAIL_RESULT_UNKNOWN;
            case CREDENTIALS_UNAVAILABLE:
                return PassFlowResultCode.FAIL_CREDENTIALS_UNAVAILABLE;
            default:
                return PassFlowResultCode.FAIL;
        }
    }

    /** Membership or third party rejection of a previous generation device */
    private static boolean isLegacyRejection(@Nullable String code, @Nullable Integer reason) {
        if (code != null) {
            return code.startsWith("A-2") || code.startsWith("B-") || code.startsWith("C-");
        }

        if (reason == null) {
            return false;
        }

        switch (reason) {
            case BLEFailCode.PerfectGymNoAccess:
            case BLEFailCode.BenefitsInvalidCard:
            case BLEFailCode.BenefitsLimitReached:
            case BLEFailCode.BenefitsNotAllowedClub:
            case BLEFailCode.BenefitsInvalidInstallationId:
            case BLEFailCode.BenefitsBlockedCard:
                return true;
            default:
                return false;
        }
    }
}
