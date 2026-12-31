package com.armongate.mobilepasssdk.protocol;

import org.spongycastle.asn1.sec.SECNamedCurves;
import org.spongycastle.asn1.x9.X9ECParameters;
import org.spongycastle.crypto.agreement.ECDHBasicAgreement;
import org.spongycastle.crypto.digests.SHA256Digest;
import org.spongycastle.crypto.engines.AESEngine;
import org.spongycastle.crypto.generators.HKDFBytesGenerator;
import org.spongycastle.crypto.macs.HMac;
import org.spongycastle.crypto.modes.CBCBlockCipher;
import org.spongycastle.crypto.paddings.PaddedBufferedBlockCipher;
import org.spongycastle.crypto.params.ECDomainParameters;
import org.spongycastle.crypto.params.ECPrivateKeyParameters;
import org.spongycastle.crypto.params.ECPublicKeyParameters;
import org.spongycastle.crypto.params.HKDFParameters;
import org.spongycastle.crypto.params.KeyParameter;
import org.spongycastle.crypto.params.ParametersWithIV;
import org.spongycastle.crypto.util.PrivateKeyFactory;
import org.spongycastle.util.BigIntegers;

import java.math.BigInteger;
import java.security.SecureRandom;

/** Primitives of the Mac+ Bluetooth protocol (section 4) */
final class BleCrypto {

    private static final X9ECParameters     CURVE   = SECNamedCurves.getByName("secp256r1");
    private static final ECDomainParameters DOMAIN  = new ECDomainParameters(CURVE.getCurve(), CURVE.getG(), CURVE.getN(), CURVE.getH());

    private BleCrypto() { }

    static BigInteger generatePrivateKey(SecureRandom random) {
        BigInteger value;

        do {
            value = new BigInteger(256, random);
        } while (value.signum() == 0 || value.compareTo(DOMAIN.getN()) >= 0);

        return value;
    }

    /** Uncompressed, 65 bytes */
    static byte[] publicKey(BigInteger privateKey) {
        return DOMAIN.getG().multiply(privateKey).normalize().getEncoded(false);
    }

    /** Private key of the member is stored in PKCS#8 format */
    static BigInteger readPkcs8PrivateKey(byte[] encoded) throws Exception {
        return ((ECPrivateKeyParameters) PrivateKeyFactory.createKey(encoded)).getD();
    }

    /** X coordinate as 32 bytes, without hashing. Rejects a point that is not on the curve. */
    static byte[] sharedSecret(BigInteger privateKey, byte[] publicKey) {
        ECDHBasicAgreement agreement = new ECDHBasicAgreement();
        agreement.init(new ECPrivateKeyParameters(privateKey, DOMAIN));

        BigInteger secret = agreement.calculateAgreement(new ECPublicKeyParameters(DOMAIN.getCurve().decodePoint(publicKey), DOMAIN));
        return BigIntegers.asUnsignedByteArray(32, secret);
    }

    static byte[] hkdf(byte[] secret, byte[] salt, byte[] info, int length) {
        HKDFBytesGenerator generator = new HKDFBytesGenerator(new SHA256Digest());
        generator.init(new HKDFParameters(secret, salt, info));

        byte[] result = new byte[length];
        generator.generateBytes(result, 0, length);
        return result;
    }

    static byte[] hmac(byte[] key, byte[]... parts) {
        HMac hmac = new HMac(new SHA256Digest());
        hmac.init(new KeyParameter(key));

        for (byte[] part : parts) {
            hmac.update(part, 0, part.length);
        }

        byte[] result = new byte[hmac.getMacSize()];
        hmac.doFinal(result, 0);
        return result;
    }

    static byte[] encryptAesCbc(byte[] key, byte[] iv, byte[] plain) throws Exception {
        PaddedBufferedBlockCipher cipher = new PaddedBufferedBlockCipher(new CBCBlockCipher(new AESEngine()));
        cipher.init(true, new ParametersWithIV(new KeyParameter(key), iv));

        byte[]  output  = new byte[cipher.getOutputSize(plain.length)];
        int     length  = cipher.processBytes(plain, 0, plain.length, output, 0);
        length += cipher.doFinal(output, length);

        return length == output.length ? output : java.util.Arrays.copyOf(output, length);
    }
}
