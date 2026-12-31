package com.armongate.mobilepasssdk.model;

import com.armongate.mobilepasssdk.flow.AttemptFailure;

public class RequestError {

    /** 0 when there is no answer from the server */
    public final int                httpStatus;
    public final AttemptFailure     failure;

    public RequestError(AttemptFailure failure) {
        this.httpStatus = failure.httpStatus != null ? failure.httpStatus : 0;
        this.failure    = failure;
    }
}
