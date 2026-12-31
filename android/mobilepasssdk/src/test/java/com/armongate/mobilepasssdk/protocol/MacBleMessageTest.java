package com.armongate.mobilepasssdk.protocol;

import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Before;
import org.junit.Test;
import org.spongycastle.util.encoders.Base64;
import org.spongycastle.util.encoders.Hex;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MacBleMessageTest {

    private JsonObject  v;
    private byte[]      challenge;
    private byte[]      devicePublicKey;
    private BigInteger  ephemeralKey;

    @Before
    public void load() throws Exception {
        v               = Vectors.load("macPlus");
        challenge       = Vectors.hex(v, "challenge");
        devicePublicKey = Vectors.hex(v, "devicePublicKey");
        ephemeralKey    = new BigInteger(1, Vectors.hex(v, "ephemeralPrivateKey"));
    }

    private List<byte[]> encrypt(byte[] content, int mtu) throws Exception {
        return MacBleMessage.encrypt(content, devicePublicKey, challenge, mtu, (byte) 0xF1, ephemeralKey);
    }

    @Test
    public void documentExampleMatchesByteForByte() throws Exception {
        assertEquals(v.get("ephemeralPublicKey").getAsString(), Vectors.hex(BleCrypto.publicKey(ephemeralKey)));

        byte[] secret = BleCrypto.sharedSecret(ephemeralKey, devicePublicKey);
        assertEquals(v.get("sharedSecret").getAsString(), Vectors.hex(secret));

        assertEquals(
                v.get("encryptionKey").getAsString() + v.get("macKey").getAsString() + v.get("iv").getAsString(),
                Vectors.hex(BleCrypto.hkdf(secret, challenge, "macfit-ble-access-v1".getBytes("UTF-8"), 80)));

        List<byte[]> frames = encrypt(v.get("plaintext").getAsString().getBytes("UTF-8"), 185);
        assertEquals(2, frames.size());
        assertEquals(v.get("start").getAsString(), Vectors.hex(frames.get(0)));
        assertEquals(v.get("chunk").getAsString(), Vectors.hex(frames.get(1)));
    }

    @Test
    public void everyMessageUsesANewKey() throws Exception {
        byte[] first    = MacBleMessage.encrypt(new byte[10], devicePublicKey, challenge, 185).get(0);
        byte[] second   = MacBleMessage.encrypt(new byte[10], devicePublicKey, challenge, 185).get(0);

        assertEquals((byte) 0xF0, first[2]);
        assertFalse(Arrays.equals(first, second));
    }

    @Test
    public void bodyIsSplitByMtu() throws Exception {
        List<byte[]> frames = encrypt(new byte[1000], 185);
        int length = 0;

        for (int i = 1; i < frames.size(); i++) {
            assertTrue(frames.get(i).length <= 182);
            assertEquals(i - 1, frames.get(i)[6]);
            length += frames.get(i).length - 7;
        }

        assertEquals(1008 + 32, length);
        assertEquals(length, ((frames.get(0)[8] & 0xff) << 8) | (frames.get(0)[9] & 0xff));
    }

    @Test
    public void limitsOfTheProtocolAreChecked() throws Exception {
        encrypt(new byte[16351], 185);
        assertTooLarge(16352, 185);
        assertTooLarge(10, 10);
    }

    @Test
    public void sequenceContinuesFromZeroAfter255() throws Exception {
        // Largest message with the smallest MTU, 13 bytes in a chunk
        List<byte[]> frames = encrypt(new byte[16351], 23);
        int length = 0;

        for (int i = 1; i < frames.size(); i++) {
            assertEquals((i - 1) % 256, frames.get(i)[6] & 0xff);
            length += frames.get(i).length - 7;
        }

        assertEquals(1261, frames.size() - 1);
        assertEquals(16384, length);
        assertEquals(length, ((frames.get(0)[8] & 0xff) << 8) | (frames.get(0)[9] & 0xff));
    }

    private void assertTooLarge(int length, int mtu) throws Exception {
        try {
            encrypt(new byte[length], mtu);
            fail();
        } catch (MacBleMessage.TooLargeException expected) { }
    }

    @Test
    public void employeeProofMatches() throws Exception {
        // PKCS#8 form of the same key, as the SDK stores it
        byte[] pkcs8 = Base64.decode("ME0CAQAwEwYHKoZIzj0CAQYIKoZIzj0DAQcEMzAxAgEBBCB4ZkFRSDhjAIERXInrN2izI16nWqhoR498s0JF+yu8gqAKBggqhkjOPQMBBw==");

        assertEquals(v.get("employeeProof").getAsString(),
                MacBleMessage.employeeProof(pkcs8, devicePublicKey, challenge, v.get("requestId").getAsString(), v.get("qrCodeId").getAsString()));
    }

    @Test
    public void contentCarriesTheRequestUntouched() throws Exception {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("memberToken", "a.b=c");
        body.put("signature", "ab/+c==");
        body.put("qrCodeId", "766D6C5A-3b1e");

        String text = new String(MacBleMessage.content(body, "42", "p/+="), "UTF-8");
        assertEquals("{\"body\":{\"memberToken\":\"a.b=c\",\"signature\":\"ab/+c==\",\"qrCodeId\":\"766D6C5A-3b1e\"},"
                + "\"employeeProof\":{\"memberId\":\"42\",\"proof\":\"p/+=\"}}", text);

        JsonObject withoutProof = new JsonParser().parse(new String(MacBleMessage.content(body, "42", null), "UTF-8")).getAsJsonObject();
        assertFalse(withoutProof.has("employeeProof"));
    }

    @Test
    public void capabilityBitSelectsTheFlow() {
        byte[] packet = new byte[84];
        packet[0] = 0x02; packet[1] = 0x01; packet[2] = 0x01;
        System.arraycopy(challenge, 0, packet, 35, 32);

        packet[83] = 0x01;
        assertNull(MacBleMessage.readChallenge(packet));
        packet[83] = 0x03;
        assertArrayEquals(challenge, MacBleMessage.readChallenge(packet));
        assertNull(MacBleMessage.readChallenge(Arrays.copyOf(packet, 83)));
    }

    @Test
    public void resultIsParsed() {
        MacBleMessage.Result failed = MacBleMessage.readResult(Hex.decode("02010c20" + "00010203" + "0190" + "06" + "412d34303031"), challenge);
        assertFalse(failed.succeeded);
        assertEquals("A-4001", failed.code);
        assertEquals(Integer.valueOf(400), failed.httpStatus);

        MacBleMessage.Result succeeded = MacBleMessage.readResult(Hex.decode("02010c21" + "00010203" + "0000" + "00"), challenge);
        assertTrue(succeeded.succeeded);
        assertNull(succeeded.code);
        assertNull(succeeded.httpStatus);

        // Another connection, unknown state, incomplete packet
        assertNull(MacBleMessage.readResult(Hex.decode("02010c2100010204000000"), challenge));
        assertNull(MacBleMessage.readResult(Hex.decode("02010c2200010203000000"), challenge));
        assertNull(MacBleMessage.readResult(Hex.decode("02010c21000102030000"), challenge));
    }

    @Test
    public void interruptionDependsOnTheLastPart() {
        MacBleTransfer transfer = new MacBleTransfer(challenge);
        assertEquals(AttemptFailure.Kind.NOT_SENT, transfer.interruption().kind);

        transfer.start(Arrays.asList(new byte[1], new byte[2]));
        assertEquals(1, transfer.next().length);
        assertEquals(AttemptFailure.Kind.NOT_SENT, transfer.interruption().kind);

        assertEquals(2, transfer.next().length);
        assertEquals(AttemptFailure.Kind.RESULT_UNKNOWN, transfer.interruption().kind);
        assertNull(transfer.next());
    }

    @Test
    public void changedListIsDetected() {
        byte[] key  = new byte[32];
        String seal = ListSeal.create(key, "[1]", "[2]");

        assertTrue(ListSeal.isValid(key, "[1]", "[2]", seal));
        assertFalse(ListSeal.isValid(key, "[1]", "[3]", seal));
        assertFalse(ListSeal.isValid(key, "[1][", "2]", seal));
        assertFalse(ListSeal.isValid(key, "[1]", "[2]", ""));
    }
}
