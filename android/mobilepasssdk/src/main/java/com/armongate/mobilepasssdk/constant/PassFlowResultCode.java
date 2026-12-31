package com.armongate.mobilepasssdk.constant;

public class PassFlowResultCode {
    public static final int CANCEL = 1;
    public static final int SUCCESS = 2;
    public static final int FAIL = 3;
    public static final int FAIL_PERMISSION = 4;
    public static final int FAIL_BLE_DISABLED = 5;
    public static final int FAIL_LOCATION_TIMEOUT = 6;
    /** The request was sent but no answer was received, the door may have been opened */
    public static final int FAIL_RESULT_UNKNOWN = 7;
    /** The app did not provide a usable token and signature */
    public static final int FAIL_CREDENTIALS_UNAVAILABLE = 8;
}
