package com.armongate.mobilepasssdk.delegate;

import java.util.Map;

/** Only the first call is taken into account. Can be called from any thread. */
public interface MobilePassCredentialCallback {
    void onSuccess(Map<String, String> values);
    void onError(Exception error);
}
