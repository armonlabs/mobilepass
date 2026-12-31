package com.armongate.mobilepasssdk.service;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.flow.CredentialValidator;
import com.armongate.mobilepasssdk.model.MobilePassRequest;
import com.armongate.mobilepasssdk.model.RequestError;
import com.armongate.mobilepasssdk.model.response.ResponseMessage;
import com.google.gson.Gson;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

/** Values that the SDK adds to the requests and error meanings of the Mac+ API (sections 3.2, 3.3 and 6.3) */
public final class MacRequest {

    private static final String CODE_REPLAYED = "REPLAYED_REQUEST";

    private MacRequest() { }

    private static final String PATH_BLUETOOTH = "/integrations/armon/ble/access";

    /** The part of a pass request that is signed, null when the id is not a UUID. The value is written as it came from the server. */
    static @Nullable String accessBody(@Nullable String qrCodeId) {
        return CredentialValidator.isUUID(qrCodeId) ? "{\"qrCodeId\":\"" + qrCodeId + "\"}" : null;
    }

    /** Request of a Bluetooth pass as Mac+ receives it from the device, null when the id is not a UUID */
    public static @Nullable MobilePassRequest bluetoothAccess(@Nullable String qrCodeId) {
        String body = accessBody(qrCodeId);
        return body != null ? new MobilePassRequest("POST", PATH_BLUETOOTH, null, body) : null;
    }

    /** Body that the device sends to Mac+. Fields of the app are kept, except for the QR code id. */
    public static Map<String, String> bluetoothBody(Map<String, String> appFields, String qrCodeId, String sdkVersion,
                                                    @Nullable String appVersion, @Nullable String installationId) {
        Map<String, String> body = new HashMap<>();
        body.put("sdkVersion", sdkVersion);
        body.put("os", "Android");

        if (appVersion != null && !appVersion.isEmpty()) {
            body.put("appVersion", appVersion);
        }

        if (installationId != null && !installationId.isEmpty()) {
            body.put("installationId", installationId);
        }

        body.putAll(appFields);
        body.put("qrCodeId", qrCodeId);

        return body;
    }

    /** Headers that the SDK knows itself */
    public static Map<String, String> sdkHeaders(String sdkVersion, @Nullable String appVersion, @Nullable String installationId, String language) {
        Map<String, String> headers = new HashMap<>();
        headers.put("x-armon-sdk-version", sdkVersion);
        headers.put("x-os", "Android");
        headers.put("accept-language", language);

        if (appVersion != null && !appVersion.isEmpty()) {
            headers.put("x-app-version", appVersion);
        }

        if (installationId != null && !installationId.isEmpty()) {
            headers.put("x-mobkit-deviceid", installationId);
        }

        return headers;
    }

    /** Headers of the app are never changed since they may be signed, the SDK only adds the missing ones */
    public static Map<String, String> merge(Map<String, String> appHeaders, Map<String, String> sdkHeaders) {
        Set<String> names = new HashSet<>();

        for (String name : appHeaders.keySet()) {
            names.add(name.toLowerCase(Locale.ROOT));
        }

        Map<String, String> headers = new HashMap<>(appHeaders);

        for (Map.Entry<String, String> header : sdkHeaders.entrySet()) {
            if (!names.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                headers.put(header.getKey(), header.getValue());
            }
        }

        return headers;
    }

    /** Answer of the server other than success. The body can be empty, e.g. on 401. */
    static RequestError rejected(int httpStatus, @Nullable byte[] body) {
        ResponseMessage content = null;

        try {
            content = body != null ? new Gson().fromJson(new String(body, Charset.forName("UTF-8")), ResponseMessage.class) : null;
        } catch (Exception ignored) {
            // Not every error comes from the application, e.g. a gateway page
        }

        String code = content != null && content.code != null && !content.code.trim().isEmpty() ? content.code : null;

        // The network layer may repeat a request on its own when a connection
        // drops, in that case this is the answer to the second copy
        return new RequestError(CODE_REPLAYED.equals(code)
                ? AttemptFailure.resultUnknown(code, httpStatus)
                : AttemptFailure.serverRejected(code, httpStatus));
    }

    /** No answer. Only the listed causes prove that the request has never left the phone. */
    static RequestError withoutAnswer(@Nullable Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnknownHostException
                    || cause instanceof ConnectException
                    || cause instanceof NoRouteToHostException
                    || cause instanceof SSLHandshakeException
                    || cause instanceof SSLPeerUnverifiedException) {
                return new RequestError(AttemptFailure.notSent());
            }
        }

        return new RequestError(AttemptFailure.resultUnknown(null, null));
    }
}
