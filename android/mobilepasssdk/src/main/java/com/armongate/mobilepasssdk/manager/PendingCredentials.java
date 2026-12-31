package com.armongate.mobilepasssdk.manager;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.model.MobilePassRequest;

import java.util.Map;

/**
 * Credentials of a Bluetooth attempt, asked while scanning so that the member
 * does not wait for them after the device is found. Used on the main thread only.
 */
public final class PendingCredentials {

    private boolean                     completed = false;
    private Map<String, String>         fields;
    private CredentialManager.Listener  listener;

    PendingCredentials(MobilePassRequest request) {
        CredentialManager.getInstance().requestBluetoothFields(request, new CredentialManager.Listener() {
            @Override
            public void onCompleted(@Nullable Map<String, String> result) {
                completed   = true;
                fields      = result;
                deliver();
            }
        });
    }

    void whenReady(CredentialManager.Listener listener) {
        this.listener = listener;
        deliver();
    }

    private void deliver() {
        if (completed && listener != null) {
            CredentialManager.Listener  target = listener;
            Map<String, String>         result = fields;

            // A signature is valid for a single message
            listener    = null;
            fields      = null;

            target.onCompleted(result);
        }
    }
}
