package com.armongate.mobilepasssdk.protocol;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.spongycastle.util.encoders.Hex;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;

/** Values shared with the iOS tests */
final class Vectors {

    static JsonObject load(String section) throws Exception {
        File directory = new File("").getAbsoluteFile();

        while (directory != null && !new File(directory, "testdata/ble-vectors.json").exists()) {
            directory = directory.getParentFile();
        }

        try (Reader reader = new InputStreamReader(new FileInputStream(new File(directory, "testdata/ble-vectors.json")), "UTF-8")) {
            return new JsonParser().parse(reader).getAsJsonObject().getAsJsonObject(section);
        }
    }

    static byte[] hex(JsonObject source, String key) {
        return Hex.decode(source.get(key).getAsString());
    }

    static String hex(byte[] data) {
        return Hex.toHexString(data);
    }
}
