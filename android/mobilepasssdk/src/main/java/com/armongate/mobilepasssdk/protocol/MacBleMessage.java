package com.armongate.mobilepasssdk.protocol;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.constant.PacketHeaders;
import com.armongate.mobilepasssdk.util.ArrayUtil;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import org.spongycastle.util.encoders.Base64;

import java.math.BigInteger;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Messages of the Mac+ Bluetooth protocol (sections 2-5 and 8) */
public final class MacBleMessage {

    private static final Charset    UTF8                = Charset.forName("UTF-8");
    private static final byte[]     INFO_ACCESS         = "macfit-ble-access-v1".getBytes(UTF8);
    private static final byte[]     INFO_EMPLOYEE       = "macfit-ble-employee-v1".getBytes(UTF8);

    private static final int        CHALLENGE_OFFSET    = 35;
    private static final int        CHALLENGE_LENGTH    = 32;
    private static final int        CAPABILITY_OFFSET   = 83;
    private static final int        CONNECTION_ID_LENGTH = 4;
    private static final int        CHUNK_HEADER_LENGTH = 7;
    private static final int        TAG_LENGTH          = 32;

    public static final int         MAX_BODY_LENGTH     = 16384;

    private MacBleMessage() { }

    /** The message cannot be carried over Bluetooth, nothing has been sent */
    public static class TooLargeException extends Exception {
        TooLargeException(String message) {
            super(message);
        }
    }

    public static class Result {
        public final boolean            succeeded;
        public final @Nullable String   code;
        /** Null when the device decided without an answer of Mac+ */
        public final @Nullable Integer  httpStatus;

        Result(boolean succeeded, @Nullable String code, @Nullable Integer httpStatus) {
            this.succeeded  = succeeded;
            this.code       = code;
            this.httpStatus = httpStatus;
        }
    }

    // Received packets

    /** Challenge of a device that supports the Mac+ flow, null for every other packet */
    public static @Nullable byte[] readChallenge(byte[] packet) {
        boolean isChallenge = packet.length > CAPABILITY_OFFSET
                && packet[0] == 0x02
                && packet[1] == PacketHeaders.PROTOCOLV2.GROUP.AUTH
                && packet[2] == PacketHeaders.PROTOCOLV2.AUTH.PUBLICKEY_CHALLENGE;

        if (!isChallenge || (packet[CAPABILITY_OFFSET] & PacketHeaders.PROTOCOLV2.CAPABILITY.MAC_PLUS) == 0) {
            return null;
        }

        return Arrays.copyOfRange(packet, CHALLENGE_OFFSET, CHALLENGE_OFFSET + CHALLENGE_LENGTH);
    }

    public static boolean isResult(byte[] packet) {
        return packet.length >= 3
                && packet[0] == 0x02
                && packet[1] == PacketHeaders.PROTOCOLV2.GROUP.AUTH
                && packet[2] == PacketHeaders.PROTOCOLV2.AUTH.MAC_PLUS_RESULT;
    }

    /** Null when the packet is malformed or belongs to another connection */
    public static @Nullable Result readResult(byte[] packet, byte[] challenge) {
        if (!isResult(packet) || packet.length < 11) {
            return null;
        }

        if (packet[3] != PacketHeaders.PROTOCOLV2.COMMON.SUCCESS && packet[3] != PacketHeaders.PROTOCOLV2.COMMON.FAILURE) {
            return null;
        }

        if (!Arrays.equals(Arrays.copyOfRange(packet, 4, 8), connectionId(challenge))) {
            return null;
        }

        int     httpStatus  = ((packet[8] & 0xff) << 8) | (packet[9] & 0xff);
        int     codeLength  = Math.min(packet[10] & 0xff, packet.length - 11);
        String  code        = new String(packet, 11, codeLength, UTF8).trim();

        return new Result(
                packet[3] == PacketHeaders.PROTOCOLV2.COMMON.SUCCESS,
                code.isEmpty() ? null : code,
                httpStatus == 0 ? null : httpStatus);
    }

    // Content

    /** The body is what the device sends to Mac+ */
    public static byte[] content(Map<String, String> body, String memberId, @Nullable String employeeProof) {
        JsonObject fields = new JsonObject();

        for (Map.Entry<String, String> field : body.entrySet()) {
            fields.addProperty(field.getKey(), field.getValue());
        }

        JsonObject content = new JsonObject();
        content.add("body", fields);

        if (employeeProof != null) {
            JsonObject proof = new JsonObject();
            proof.addProperty("memberId", memberId);
            proof.addProperty("proof", employeeProof);
            content.add("employeeProof", proof);
        }

        Gson gson = new GsonBuilder().disableHtmlEscaping().create();
        return gson.toJson(content).getBytes(UTF8);
    }

    /** Proof with the registered key of the member, the device lets employees through with it while Mac+ is not reachable */
    public static String employeeProof(byte[] memberPrivateKeyPkcs8, byte[] devicePublicKey, byte[] challenge, String requestId, String qrCodeId) throws Exception {
        byte[] secret   = BleCrypto.sharedSecret(BleCrypto.readPkcs8PrivateKey(memberPrivateKeyPkcs8), devicePublicKey);
        byte[] key      = BleCrypto.hkdf(secret, challenge, INFO_EMPLOYEE, 32);

        return Base64.toBase64String(BleCrypto.hmac(key, (requestId + "\n" + qrCodeId).getBytes(UTF8)));
    }

    // Sent messages

    /** Start message followed by the chunks, encrypted with a new single-use key */
    public static List<byte[]> encrypt(byte[] content, byte[] devicePublicKey, byte[] challenge, int mtu) throws Exception {
        return encrypt(content, devicePublicKey, challenge, mtu, PacketHeaders.PLATFORM_ANDROID, BleCrypto.generatePrivateKey(new SecureRandom()));
    }

    static List<byte[]> encrypt(byte[] content, byte[] devicePublicKey, byte[] challenge, int mtu, byte platform, BigInteger ephemeralPrivateKey) throws Exception {
        int chunkLength = mtu - 3 - CHUNK_HEADER_LENGTH;

        // Padding always adds at least one byte
        int bodyLength = (content.length / 16 + 1) * 16 + TAG_LENGTH;

        if (bodyLength > MAX_BODY_LENGTH) {
            throw new TooLargeException("Message is too large for Bluetooth: " + bodyLength);
        }

        if (chunkLength < 1) {
            throw new TooLargeException("Message does not fit the connection, MTU: " + mtu);
        }

        byte[] keys = BleCrypto.hkdf(BleCrypto.sharedSecret(ephemeralPrivateKey, devicePublicKey), challenge, INFO_ACCESS, 80);

        byte[] start = ArrayUtil.concat(
                new byte[] { 0x01, PacketHeaders.PROTOCOLV2.AUTH.MAC_PLUS_START, platform, 0x01 },
                connectionId(challenge),
                new byte[] { (byte) (bodyLength >> 8), (byte) bodyLength },
                BleCrypto.publicKey(ephemeralPrivateKey));

        byte[] ciphertext   = BleCrypto.encryptAesCbc(Arrays.copyOfRange(keys, 0, 32), Arrays.copyOfRange(keys, 64, 80), content);
        byte[] tag          = BleCrypto.hmac(Arrays.copyOfRange(keys, 32, 64), start, ciphertext);
        byte[] body         = ArrayUtil.concat(ciphertext, tag);

        List<byte[]> frames = new ArrayList<>();
        frames.add(start);

        for (int offset = 0, sequence = 0; offset < body.length; offset += chunkLength, sequence++) {
            frames.add(ArrayUtil.concat(
                    new byte[] { 0x01, PacketHeaders.PROTOCOLV2.AUTH.MAC_PLUS_CHUNK },
                    connectionId(challenge),
                    // One byte, continues from 0 after 255
                    new byte[] { (byte) sequence },
                    Arrays.copyOfRange(body, offset, Math.min(offset + chunkLength, body.length))));
        }

        return frames;
    }

    private static byte[] connectionId(byte[] challenge) {
        return Arrays.copyOf(challenge, CONNECTION_ID_LENGTH);
    }
}
