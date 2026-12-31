package com.armongate.mobilepasssdk.delegate;

import com.armongate.mobilepasssdk.model.MobilePassRequest;

/**
 * Implemented by the app. The SDK does not hold any credentials, it
 * asks the app for the ones of every request and forwards them as they are.
 *
 * The channel decides which function is called. Both are called on the main
 * thread, the answer is expected within 10 seconds and must have new values
 * each time. Their names are in the Mac+ integration document.
 */
public interface MobilePassCredentialProvider {

    /** The phone sends the request itself. The answer has HTTP headers. */
    void getHeaders(MobilePassRequest request, MobilePassCredentialCallback callback);

    /**
     * Pass over Bluetooth, the device at the door sends the request.
     * The answer has fields of the request body.
     */
    void getBluetoothFields(MobilePassRequest request, MobilePassCredentialCallback callback);
}
