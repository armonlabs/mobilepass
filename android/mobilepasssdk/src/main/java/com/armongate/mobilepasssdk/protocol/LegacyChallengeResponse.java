package com.armongate.mobilepasssdk.protocol;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.constant.PacketHeaders;
import com.armongate.mobilepasssdk.enums.Language;
import com.armongate.mobilepasssdk.model.BLEScanConfiguration;
import com.armongate.mobilepasssdk.util.ArrayUtil;
import com.armongate.mobilepasssdk.util.ConverterUtil;

/**
 * Challenge responses for devices without the Mac+ capability (0x05 - 0x08).
 *
 * Moved out of BluetoothManager without a change in the bytes, see the packets
 * captured from 2.3.0 in testdata/ble-vectors.json.
 */
public final class LegacyChallengeResponse {

    private LegacyChallengeResponse() { }

    public static byte[] build(BLEScanConfiguration configuration, @Nullable String installationId, boolean supportsResultCode, byte[] encryptedChallenge) {
        if (configuration.dataUserBarcode == null || configuration.dataUserBarcode.isEmpty()) {
            // Direction challenge has no result code variant
            return direction(configuration, encryptedChallenge);
        }

        return macfit(configuration, installationId, supportsResultCode, encryptedChallenge);
    }

    private static byte[] direction(BLEScanConfiguration configuration, byte[] encryptedChallenge) {
        byte[] resultData = new byte[] {
                PacketHeaders.PROTOCOLV2.GROUP.AUTH,
                PacketHeaders.PROTOCOLV2.AUTH.DIRECTION_CHALLENGE,
                PacketHeaders.PLATFORM_ANDROID
        };

        resultData = ArrayUtil.concat(resultData, ConverterUtil.stringToData(configuration.dataUserId, 16, (byte)0, false));
        resultData = ArrayUtil.concat(resultData, ConverterUtil.stringToData(configuration.hardwareId, 16, (byte)0, false));
        resultData = ArrayUtil.add(resultData, ConverterUtil.mergeToData(configuration.deviceNumber, configuration.direction, configuration.relayNumber));

        return ArrayUtil.concat(resultData, encryptedChallenge);
    }

    private static byte[] macfit(BLEScanConfiguration configuration, @Nullable String installationId, boolean supportsResultCode, byte[] encryptedChallenge) {
        boolean hasInstallationId = installationId != null && !installationId.isEmpty();

        // The result code type carries the same body as the installationId type,
        // including the length prefix, so it is also used when there is no
        // installationId - the length is then zero. Without a capability byte
        // nothing changes: older firmware keeps receiving 0x07 or 0x06 exactly as
        // before. Sending 0x08 to firmware that does not know it would be parsed
        // as a direction challenge and fail the pass, hence the capability check.
        byte challengeHeader;

        if (supportsResultCode) {
            challengeHeader = PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE_WITH_RESULTCODE;
        } else if (hasInstallationId) {
            challengeHeader = PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE_WITH_INSTALLATIONID;
        } else {
            challengeHeader = PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE;
        }

        // Body shape follows the opcode, never a separate flag. If these two ever
        // drift apart the device reads the length byte where the encrypted
        // challenge starts and every pass fails.
        boolean carriesInstallationId = challengeHeader != PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE;

        byte[] resultData = new byte[] {
                PacketHeaders.PROTOCOLV2.GROUP.AUTH,
                challengeHeader,
                PacketHeaders.PLATFORM_ANDROID
        };

        resultData = ArrayUtil.concat(resultData, ConverterUtil.stringToData(configuration.dataUserId, 16, (byte)0, false));
        resultData = ArrayUtil.concat(resultData, ConverterUtil.stringToData(configuration.dataUserBarcode, 16, (byte)0, false));
        resultData = ArrayUtil.concat(resultData, ConverterUtil.hexStringToBytes(configuration.qrCodeId.replace("-", "")));
        resultData = ArrayUtil.add(resultData, configuration.language == Language.EN ? (byte)0x01 : (byte)0x00);

        // An empty installationId is sent as a zero length, which the device reads
        // as "no installation id"
        if (carriesInstallationId) {
            byte[] installationIdBytes = hasInstallationId ? installationId.getBytes() : new byte[0];
            resultData = ArrayUtil.add(resultData, (byte) installationIdBytes.length);
            resultData = ArrayUtil.concat(resultData, installationIdBytes);
        }

        return ArrayUtil.concat(resultData, encryptedChallenge);
    }
}
