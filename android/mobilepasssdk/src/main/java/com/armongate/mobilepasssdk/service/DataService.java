package com.armongate.mobilepasssdk.service;

import com.armongate.mobilepasssdk.model.request.RequestPagination;
import com.armongate.mobilepasssdk.model.request.RequestSetUserData;
import com.armongate.mobilepasssdk.model.response.ResponseAccessPointList;

public class DataService {

    public void sendUserInfo(RequestSetUserData request, final BaseService.ServiceResultListener<Object> listener) {
        BaseService.getInstance().requestPost("/armon/setpublickey", BaseService.toJson(request), null, listener);
    }

    public void getAccessList(RequestPagination pagination, Long syncDate, final BaseService.ServiceResultListener<ResponseAccessPointList> listener) {
        String query = "t=" + pagination.t + "&s=" + pagination.s;

        if (syncDate != null) {
            query = query + "&d=" + syncDate.toString();
        }

        BaseService.getInstance().requestGet("/armon/listAccessPointsRequest", query, ResponseAccessPointList.class, listener);
    }
}
