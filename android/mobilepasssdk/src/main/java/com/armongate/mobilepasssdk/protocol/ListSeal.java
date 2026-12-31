package com.armongate.mobilepasssdk.protocol;

import org.spongycastle.util.encoders.Base64;

import java.nio.charset.Charset;
import java.security.MessageDigest;

/** HMAC over the stored definition list */
public final class ListSeal {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private ListSeal() { }

    public static String create(byte[] key, String qrCodes, String accessPoints) {
        byte[] first = qrCodes.getBytes(UTF8);

        // Length keeps the border between the two texts fixed
        return Base64.toBase64String(BleCrypto.hmac(key, (first.length + "\n").getBytes(UTF8), first, accessPoints.getBytes(UTF8)));
    }

    public static boolean isValid(byte[] key, String qrCodes, String accessPoints, String seal) {
        return MessageDigest.isEqual(create(key, qrCodes, accessPoints).getBytes(UTF8), seal.getBytes(UTF8));
    }
}
