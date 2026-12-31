package com.armongate.mobilepasssdk.service;

import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.model.MobilePassRequest;
import com.armongate.mobilepasssdk.model.RequestError;
import com.armongate.mobilepasssdk.model.response.ResponseMessage;

public class AccessPointService {

    private static final String PATH_REMOTE = "/armon/access";

    /** Result code arrives in the body for success and in the failure for the rest */
    public void remoteOpen(String qrCodeId, final BaseService.ServiceResultListener<ResponseMessage> listener) {
        String body = MacRequest.accessBody(qrCodeId);

        if (body == null) {
            listener.onError(new RequestError(AttemptFailure.notSent()));
            return;
        }

        BaseService.getInstance().requestAccess(new MobilePassRequest("POST", PATH_REMOTE, null, body), ResponseMessage.class, listener);
    }
}
