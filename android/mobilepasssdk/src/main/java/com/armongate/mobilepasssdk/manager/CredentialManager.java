package com.armongate.mobilepasssdk.manager;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.delegate.MobilePassCredentialCallback;
import com.armongate.mobilepasssdk.delegate.MobilePassCredentialProvider;
import com.armongate.mobilepasssdk.flow.CredentialValidator;
import com.armongate.mobilepasssdk.model.MobilePassRequest;

import java.util.HashMap;
import java.util.Map;

/** Asks the app for the credentials of a single request. They are used once, never stored and never logged. */
public class CredentialManager {

    public interface Listener {
        /** Called once, on the main thread. Null when the app did not provide usable credentials. */
        void onCompleted(@Nullable Map<String, String> values);
    }

    private static final long TIMEOUT_MS = 10000;

    // Singleton

    private static CredentialManager instance = null;
    private CredentialManager() { }

    public static synchronized CredentialManager getInstance() {
        if (instance == null) {
            instance = new CredentialManager();
        }

        return instance;
    }

    private final CredentialValidator   validator   = new CredentialValidator();
    private final Handler               mainHandler = new Handler(Looper.getMainLooper());

    // Public Functions

    /** Headers of a request that the phone sends */
    public void requestHeaders(MobilePassRequest request, Listener listener) {
        this.request(request, false, listener);
    }

    /** Body fields of a request that the device sends */
    public void requestBluetoothFields(MobilePassRequest request, Listener listener) {
        this.request(request, true, listener);
    }

    // Private Functions

    private void request(final MobilePassRequest request, final boolean isBluetooth, final Listener listener) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                ask(request, isBluetooth, listener);
            }
        });
    }

    private void ask(final MobilePassRequest request, final boolean isBluetooth, final Listener listener) {
        MobilePassCredentialProvider provider = ConfigurationManager.getInstance().getCredentialProvider();

        if (provider == null) {
            LogManager.getInstance().error("Credential provider is not set, request cannot be sent", null);
            listener.onCompleted(null);
            return;
        }

        final boolean[] answered = { false };
        final long      askedAt  = SystemClock.elapsedRealtime();

        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                if (!answered[0]) {
                    answered[0] = true;
                    LogManager.getInstance().warn("App did not provide credentials in time for " + request.path, null);
                    listener.onCompleted(null);
                }
            }
        };

        mainHandler.postDelayed(timeout, TIMEOUT_MS);

        MobilePassCredentialCallback callback = new MobilePassCredentialCallback() {
            @Override
            public void onSuccess(Map<String, String> values) {
                // The app may go on using its own map
                complete(values != null ? new HashMap<>(values) : null, false);
            }

            @Override
            public void onError(Exception error) {
                complete(null, true);
            }

            private void complete(final Map<String, String> values, final boolean failed) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (answered[0]) {
                            return;
                        }

                        answered[0] = true;
                        mainHandler.removeCallbacks(timeout);

                        // Details of the app's error are not logged, they may contain the token
                        String problem = failed ? "app reported an error" : validator.check(values,
                                isBluetooth ? CredentialValidator.REQUEST_ID_FIELD : CredentialValidator.REQUEST_ID_HEADER);

                        if (problem != null) {
                            LogManager.getInstance().warn("Credentials are not available for " + request.path + ": " + problem, null);
                        } else {
                            LogManager.getInstance().info("App provided credentials for " + request.path + " in " + (SystemClock.elapsedRealtime() - askedAt) + "ms");
                        }

                        listener.onCompleted(problem == null ? values : null);
                    }
                });
            }
        };

        try {
            if (isBluetooth) {
                provider.getBluetoothFields(request, callback);
            } else {
                provider.getHeaders(request, callback);
            }
        } catch (Exception ex) {
            callback.onError(ex);
        }
    }
}
