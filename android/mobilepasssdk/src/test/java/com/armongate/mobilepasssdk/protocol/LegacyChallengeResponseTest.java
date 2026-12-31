package com.armongate.mobilepasssdk.protocol;

import com.armongate.mobilepasssdk.enums.Language;
import com.armongate.mobilepasssdk.model.BLEScanConfiguration;
import com.armongate.mobilepasssdk.model.response.ResponseAccessPointListTerminal;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;
import org.spongycastle.util.encoders.Hex;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;

/** Devices without the Mac+ capability must receive exactly what 2.3.0 sent */
public class LegacyChallengeResponseTest {

    private static final int ENCRYPTED_LENGTH = 48;

    @Test
    public void packetsAreUnchanged() throws Exception {
        JsonObject legacy = Vectors.load("legacy");

        for (JsonElement element : legacy.getAsJsonArray("cases")) {
            JsonObject  item        = element.getAsJsonObject();
            String      expected    = item.get("android").getAsString();
            byte[]      encrypted   = Hex.decode(expected.substring(expected.length() - ENCRYPTED_LENGTH * 2));

            BLEScanConfiguration configuration = new BLEScanConfiguration(
                    new ArrayList<ResponseAccessPointListTerminal>(),
                    legacy.get("memberId").getAsString(),
                    item.get("barcode").getAsString(),
                    legacy.get("qrCodeId").getAsString(),
                    legacy.get("hardwareId").getAsString(),
                    legacy.get("direction").getAsInt(),
                    legacy.get("relayNumber").getAsInt(),
                    item.get("language").getAsString().equals("en") ? Language.EN : Language.TR);

            assertEquals(item.get("name").getAsString(), expected, Vectors.hex(LegacyChallengeResponse.build(
                    configuration, item.get("installationId").getAsString(), item.get("supportsResultCode").getAsBoolean(), encrypted)));
        }
    }
}
