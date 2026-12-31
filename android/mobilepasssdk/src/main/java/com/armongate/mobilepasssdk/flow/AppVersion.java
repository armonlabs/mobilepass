package com.armongate.mobilepasssdk.flow;

import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mac+ expects 5.65.0, build suffixes such as "-uat" are left out */
public final class AppVersion {

    private static final Pattern NUMBERS = Pattern.compile("^\\d+(\\.\\d+)*");

    private AppVersion() { }

    public static @Nullable String normalize(@Nullable String version) {
        Matcher matcher = NUMBERS.matcher(version != null ? version.trim() : "");
        return matcher.find() ? matcher.group() : null;
    }
}
