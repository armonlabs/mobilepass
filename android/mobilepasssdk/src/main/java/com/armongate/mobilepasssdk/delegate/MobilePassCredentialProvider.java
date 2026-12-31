package com.armongate.mobilepasssdk.delegate;

import com.armongate.mobilepasssdk.model.MobilePassRequest;

/**
 * Implemented by the app. The SDK does not sign anything, it asks the app for
 * the member token and signature of every request and forwards them as they are.
 *
 * The channel decides which function is called. Both are called on the main
 * thread, the answer is expected within 10 seconds and must have a new request
 * id (UUID) each time.
 */
public interface MobilePassCredentialProvider {

    /** The phone sends the request to Mac+. The answer has HTTP headers: Authorization, X-Request-Id, X-Signature... */
    void getHeaders(MobilePassRequest request, MobilePassCredentialCallback callback);

    /**
     * The device at the door sends the request to Mac+, the phone gives it the content over Bluetooth.
     * The answer has fields of the body: memberToken, requestId, signature...
     */
    void getBluetoothFields(MobilePassRequest request, MobilePassCredentialCallback callback);
}
