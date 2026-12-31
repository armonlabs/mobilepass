package com.armongate.mobilepasssdk.flow;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Check of the values that the app provides. Their meaning is between the app
 * and Mac+, except for the request id: the device reports the result of a pass
 * with it and it must never be used twice.
 */
public final class CredentialValidator {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String REQUEST_ID_FIELD  = "requestId";

    private static final Pattern UUID       = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern NAME       = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]+");
    /** Printable, cannot start or end with a space */
    private static final Pattern VALUE      = Pattern.compile("[\\x21-\\x7E]([\\x20-\\x7E]*[\\x21-\\x7E])?");

    private static final int REMEMBERED_REQUEST_COUNT = 500;

    private final LinkedHashSet<String> usedRequestIds = new LinkedHashSet<>();

    public static boolean isUUID(@Nullable String value) {
        return matches(UUID, value);
    }

    /** Request id among the headers of a request, it is not a secret and matches the logs of the SDK, the device and Mac+ */
    public static @Nullable String requestIdOf(Map<String, String> headers) {
        for (Map.Entry<String, String> item : headers.entrySet()) {
            if (REQUEST_ID_HEADER.equalsIgnoreCase(item.getKey())) {
                return item.getValue();
            }
        }

        return null;
    }

    /** Null when the values can be used, otherwise the reason without any of the values */
    public synchronized @Nullable String check(@Nullable Map<String, String> values, String requestIdName) {
        if (values == null) {
            return "answer is empty";
        }

        Set<String> names       = new HashSet<>();
        String      requestId   = null;

        for (Map.Entry<String, String> item : values.entrySet()) {
            String name = item.getKey();

            if (!matches(NAME, name) || !names.add(name.toLowerCase(Locale.ROOT))) {
                return "a name is invalid or repeated";
            }

            if (!matches(VALUE, item.getValue())) {
                return name + " is empty or has invalid characters";
            }

            // Only the names of headers are case insensitive
            if (name.equals(requestIdName) || (requestIdName.equals(REQUEST_ID_HEADER) && name.equalsIgnoreCase(requestIdName))) {
                requestId = item.getValue();
            }
        }

        if (!isUUID(requestId)) {
            return requestIdName + " is missing or not a UUID";
        }

        if (!usedRequestIds.add(requestId.toLowerCase(Locale.ROOT))) {
            return requestIdName + " has been used before";
        }

        if (usedRequestIds.size() > REMEMBERED_REQUEST_COUNT) {
            usedRequestIds.remove(usedRequestIds.iterator().next());
        }

        return null;
    }

    private static boolean matches(Pattern pattern, @Nullable String value) {
        return value != null && pattern.matcher(value).matches();
    }
}
