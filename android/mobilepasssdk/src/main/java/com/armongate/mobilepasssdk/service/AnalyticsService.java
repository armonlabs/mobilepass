package com.armongate.mobilepasssdk.service;

import android.content.Context;

import com.armongate.mobilepasssdk.constant.LogCodes;
import com.armongate.mobilepasssdk.constant.StorageKeys;
import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.manager.LogManager;
import com.armongate.mobilepasssdk.manager.StorageManager;
import com.armongate.mobilepasssdk.model.AnalyticsQueueItem;
import com.armongate.mobilepasssdk.model.RequestError;
import com.armongate.mobilepasssdk.model.request.RequestAnalyticsData;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * Sends stored records one by one, since each of them needs its own headers
 * from the app. A record stays in the queue until the server accepts it or it gets too old.
 */
public class AnalyticsService {

    private static final long MAX_AGE_MS = 72L * 3600 * 1000;

    private static boolean isSending = false;

    /** Must be called on the main thread */
    public void sendAnalytics(Context context, RequestAnalyticsData request) {
        List<AnalyticsQueueItem> queue = new ArrayList<>();

        for (AnalyticsQueueItem item : loadQueue(context)) {
            // Order must not change while a record is being sent
            if (isSending || item.timestamp > System.currentTimeMillis() - MAX_AGE_MS) {
                queue.add(item);
            }
        }

        queue.add(new AnalyticsQueueItem(request));
        saveQueue(context, queue);

        if (!isSending) {
            isSending = true;
            sendNext(context, 0);
        }
    }

    private void sendNext(final Context context, final int index) {
        List<AnalyticsQueueItem> queue = loadQueue(context);

        if (index >= queue.size()) {
            isSending = false;
            return;
        }

        String body = BaseService.toJson(queue.get(index).request);

        BaseService.getInstance().requestPost("/armon/analytics", body, null, new BaseService.ServiceResultListener<Object>() {
            @Override
            public void onCompleted(Object result) {
                List<AnalyticsQueueItem> current = loadQueue(context);

                if (index < current.size()) {
                    current.remove(index);
                    saveQueue(context, current);
                }

                sendNext(context, index);
            }

            @Override
            public void onError(RequestError error) {
                if (error.failure.kind == AttemptFailure.Kind.SERVER_REJECTED) {
                    // Problem may be about this record only
                    sendNext(context, index + 1);
                } else {
                    // No connection or no credentials, the rest would fail as well
                    isSending = false;
                }
            }
        });
    }

    private List<AnalyticsQueueItem> loadQueue(Context context) {
        try {
            String data = StorageManager.getInstance().getValue(context, StorageKeys.ANALYTICS_QUEUE);
            Type listType = new TypeToken<ArrayList<AnalyticsQueueItem>>(){}.getType();
            List<AnalyticsQueueItem> queue = new Gson().fromJson(data, listType);
            return queue != null ? queue : new ArrayList<AnalyticsQueueItem>();
        } catch (Exception e) {
            LogManager.getInstance().error("Failed to load analytics queue: " + e.getLocalizedMessage(), LogCodes.OTHER);
            return new ArrayList<>();
        }
    }

    private void saveQueue(Context context, List<AnalyticsQueueItem> queue) {
        try {
            StorageManager.getInstance().setValue(context, StorageKeys.ANALYTICS_QUEUE, new Gson().toJson(queue));
        } catch (Exception e) {
            LogManager.getInstance().error("Failed to save analytics queue: " + e.getLocalizedMessage(), LogCodes.OTHER);
        }
    }
}
