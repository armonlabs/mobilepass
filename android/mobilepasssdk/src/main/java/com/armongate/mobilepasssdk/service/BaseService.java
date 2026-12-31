package com.armongate.mobilepasssdk.service;

import android.content.Context;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.android.volley.DefaultRetryPolicy;
import com.android.volley.NetworkResponse;
import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.Response;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.HttpHeaderParser;
import com.android.volley.toolbox.HurlStack;
import com.android.volley.toolbox.Volley;
import com.armongate.mobilepasssdk.constant.SdkInfo;
import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.flow.CredentialValidator;
import com.armongate.mobilepasssdk.manager.ConfigurationManager;
import com.armongate.mobilepasssdk.manager.CredentialManager;
import com.armongate.mobilepasssdk.manager.LogManager;
import com.armongate.mobilepasssdk.model.MobilePassRequest;
import com.armongate.mobilepasssdk.model.RequestError;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.Map;

/** Sends requests to Mac+. The app gives the headers of every request, nothing is retried automatically. */
public class BaseService {

    /** Called on the main thread */
    public interface ServiceResultListener<T> {
        void onCompleted(@Nullable T result);
        void onError(RequestError error);
    }

    // Constants

    private static final Charset    UTF8                = Charset.forName("UTF-8");
    private static final int        TIMEOUT_MS          = 30000;
    /** Mac+ may need up to 55 seconds for the decision */
    private static final int        TIMEOUT_ACCESS_MS   = 60000;

    // Singleton

    private static BaseService instance = null;

    private BaseService() { }

    public static BaseService getInstance() {
        if (instance == null) {
            instance = new BaseService();
        }

        return instance;
    }

    // Private Fields

    private RequestQueue    requestQueue;
    private Context         activeContext;
    private String          cachedUserAgent = null;

    // Public Functions

    public void setContext(Context context) {
        this.activeContext = context;
    }

    public <T> void requestGet(String path, String query, @Nullable Class<T> clazz, ServiceResultListener<T> listener) {
        this.send(new MobilePassRequest("GET", path, query, null), false, clazz, listener);
    }

    public <T> void requestPost(String path, String body, @Nullable Class<T> clazz, ServiceResultListener<T> listener) {
        this.send(new MobilePassRequest("POST", path, null, body), false, clazz, listener);
    }

    /** Remote pass, waits longer and only 200 is a success */
    public <T> void requestAccess(MobilePassRequest request, @Nullable Class<T> clazz, ServiceResultListener<T> listener) {
        this.send(request, true, clazz, listener);
    }

    public static String toJson(Object data) {
        return new GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(data);
    }

    // Private Functions

    private <T> void send(final MobilePassRequest request, final boolean isAccess, @Nullable final Class<T> clazz, final ServiceResultListener<T> listener) {
        CredentialManager.getInstance().requestHeaders(request, new CredentialManager.Listener() {
            @Override
            public void onCompleted(@Nullable Map<String, String> headers) {
                if (headers == null) {
                    listener.onError(new RequestError(AttemptFailure.credentialsUnavailable()));
                    return;
                }

                LogManager.getInstance().info("New " + request.method + " request to " + request.path + ", request: " + CredentialValidator.requestIdOf(headers));

                try {
                    getRequestQueue().add(new MacPlusRequest<>(request, isAccess, headers, clazz, listener));
                } catch (Exception ex) {
                    LogManager.getInstance().error("Request to " + request.path + " could not be created: " + ex.getClass().getSimpleName(), null);
                    listener.onError(new RequestError(AttemptFailure.notSent()));
                }
            }
        });
    }

    private String getUserAgent() {
        if (cachedUserAgent == null) {
            java.util.Locale locale = java.util.Locale.getDefault();

            String details = "Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + "); "
                    + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + "; "
                    + (locale != null ? locale.toString() : "en_US");

            // Values come from the manufacturer, keep the header valid
            cachedUserAgent = "MobilePassSDK/" + SdkInfo.VERSION + " (" + details.replaceAll("[^\\x20-\\x7E]", "") + ")";
        }

        return cachedUserAgent;
    }

    private RequestQueue getRequestQueue() {
        if (requestQueue == null) {
            // getApplicationContext() is key, it keeps you from leaking the
            // Activity or BroadcastReceiver if someone passes one in.
            requestQueue = Volley.newRequestQueue(activeContext.getApplicationContext(), new SingleSendStack());
        }

        return requestQueue;
    }

    /** Keeps the platform from repeating or redirecting a request on its own */
    private static class SingleSendStack extends HurlStack {
        @Override
        protected HttpURLConnection createConnection(URL url) throws IOException {
            HttpURLConnection connection = super.createConnection(url);
            connection.setInstanceFollowRedirects(false);
            return connection;
        }

        @Override
        protected OutputStream createOutputStream(Request<?> request, HttpURLConnection connection, int length) throws IOException {
            // A streamed body cannot be sent a second time
            connection.setFixedLengthStreamingMode(length);
            return super.createOutputStream(request, connection, length);
        }
    }

    private class MacPlusRequest<T> extends Request<T> {

        private final Map<String, String>       headers;
        private final byte[]                    body;
        private final String                    path;
        private final boolean                   isAccess;
        private final Class<T>                  clazz;
        private final ServiceResultListener<T>  listener;
        private final long                      startedAt = SystemClock.elapsedRealtime();
        private volatile int                    answerStatus;

        MacPlusRequest(MobilePassRequest request, boolean isAccess, Map<String, String> appHeaders,
                       @Nullable Class<T> clazz, ServiceResultListener<T> listener) {
            super("GET".equals(request.method) ? Method.GET : Method.POST,
                    ConfigurationManager.getInstance().getServerURL() + request.path + (request.query != null ? "?" + request.query : ""),
                    null);

            ConfigurationManager configuration = ConfigurationManager.getInstance();

            this.path       = request.path;
            this.isAccess   = isAccess;
            this.clazz      = clazz;
            this.listener   = listener;
            this.body       = "GET".equals(request.method) ? null : request.body.getBytes(UTF8);

            Map<String, String> sdkHeaders = MacRequest.sdkHeaders(SdkInfo.VERSION, configuration.getAppVersion(),
                    isAccess ? configuration.getInstallationId() : null, configuration.getLanguage());
            sdkHeaders.put("Accept", "application/json");
            sdkHeaders.put("Cache-Control", "no-cache");
            sdkHeaders.put("User-Agent", getUserAgent());

            this.headers    = MacRequest.merge(appHeaders, sdkHeaders);

            setShouldCache(false);
            setRetryPolicy(new DefaultRetryPolicy(isAccess ? TIMEOUT_ACCESS_MS : TIMEOUT_MS, 0, 1));
        }

        @Override
        public Map<String, String> getHeaders() {
            return headers;
        }

        @Override
        public String getBodyContentType() {
            return "application/json";
        }

        @Override
        public byte[] getBody() {
            return body;
        }

        @Override
        protected Response<T> parseNetworkResponse(NetworkResponse response) {
            answerStatus = response.statusCode;

            if (isAccess && response.statusCode != 200) {
                // Only 200 confirms that the door has been opened
                return Response.error(new VolleyError(response));
            }

            if (clazz == null || response.data == null || response.data.length == 0) {
                return Response.success(null, null);
            }

            try {
                T parsed = new Gson().fromJson(new String(response.data, HttpHeaderParser.parseCharset(response.headers, "UTF-8")), clazz);
                return Response.success(parsed, null);
            } catch (Exception ex) {
                return Response.error(new VolleyError(response));
            }
        }

        @Override
        protected void deliverResponse(T response) {
            LogManager.getInstance().info("Request to " + path + " completed" + getLogDetails(answerStatus));
            listener.onCompleted(response);
        }

        @Override
        public void deliverError(VolleyError error) {
            RequestError result;

            if (error.networkResponse == null) {
                result = MacRequest.withoutAnswer(error);
            } else if (error.networkResponse.statusCode == 200) {
                // Succeeded but the content is not readable
                result = new RequestError(AttemptFailure.resultUnknown(null, 200));
            } else {
                result = MacRequest.rejected(error.networkResponse.statusCode, error.networkResponse.data);
            }

            LogManager.getInstance().warn("Request to " + path + " failed: " + result.failure.kind
                    + ", code: " + (result.failure.code != null ? result.failure.code : "None")
                    + getLogDetails(error.networkResponse != null ? error.networkResponse.statusCode : 0)
                    + (error.networkResponse == null ? ", cause: " + getCauseNames(error) : ""), null);
            listener.onError(result);
        }

        private String getLogDetails(int status) {
            return ", status: " + (status != 0 ? status : "None") + ", duration: " + (SystemClock.elapsedRealtime() - startedAt) + "ms"
                    + ", request: " + CredentialValidator.requestIdOf(headers);
        }

        /** Only the types, a message may contain parts of the request */
        private String getCauseNames(Throwable error) {
            Throwable cause = error.getCause();
            return error.getClass().getSimpleName() + (cause != null ? " / " + cause.getClass().getSimpleName() : "");
        }
    }
}
