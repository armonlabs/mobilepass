package com.armongate.mobilepasssdk.model;

import androidx.annotation.Nullable;

/** What the app needs to know about a request to give its credentials. Use the values as they are. */
public final class MobilePassRequest {

    public final String             method;
    /** Path without the server address and the query */
    public final String             path;
    /** Without the question mark, null when there is none */
    public final @Nullable String   query;
    /** Empty when the request has no body */
    public final String             body;

    public MobilePassRequest(String method, String path, @Nullable String query, @Nullable String body) {
        this.method = method;
        this.path   = path;
        this.query  = query;
        this.body   = body != null ? body : "";
    }
}
