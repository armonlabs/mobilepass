package com.armongate.mobilepasssdk.flow;

import com.armongate.mobilepasssdk.constant.PassFlowResultCode;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class PassFlowPolicyTest {

    private static void assertRetry(boolean expected, AttemptFailure failure) {
        assertEquals(failure.kind + " " + failure.code + " " + failure.reason + " " + failure.httpStatus, expected, PassFlowPolicy.canTryOtherMethod(failure));
    }

    @Test
    public void otherMethodIsTriedOnlyWhenNothingWasProcessed() {
        assertRetry(true, AttemptFailure.notSent());
        assertRetry(true, AttemptFailure.credentialsUnavailable());
        assertRetry(false, AttemptFailure.resultUnknown(null, null));

        assertRetry(true, AttemptFailure.deviceRejected("A-4001", null));
        assertRetry(true, AttemptFailure.deviceRejected("A-5006", null));
        assertRetry(false, AttemptFailure.deviceRejected("A-5005", null));
        // The same code means a refused token with 400 and an unknown member with 200
        assertRetry(true, AttemptFailure.deviceRejected("INVALID_MEMBER", 400));
        assertRetry(false, AttemptFailure.deviceRejected("INVALID_MEMBER", 200));
        for (String code : new String[] { "A-5005", "A-3001", "A-6001", "A-2001", "B-1001", "X-9999", null }) {
            assertRetry(false, AttemptFailure.deviceRejected(code, 200));
        }

        for (String code : new String[] { "A-3002", "A-4001", "A-4002", "A-6001", "INVALID_SIGNATURE", null }) {
            assertRetry(false, AttemptFailure.serverRejected(code, 403));
        }
    }

    @Test
    public void previousDevicesKeepTheirRulesExceptRejections() {
        for (int reason : new int[] { 31, 41, 42, 43, 45, 46 }) {
            assertRetry(false, AttemptFailure.legacyDeviceRejected(null, reason));
        }

        for (int reason : new int[] { 30, 40, 44 }) {
            assertRetry(true, AttemptFailure.legacyDeviceRejected(null, reason));
        }

        assertRetry(false, AttemptFailure.legacyDeviceRejected("B-1001", 30));
        assertRetry(false, AttemptFailure.legacyDeviceRejected("C-1001", 30));
        assertRetry(false, AttemptFailure.legacyDeviceRejected("A-2001", 30));
        assertRetry(true, AttemptFailure.legacyDeviceRejected("A-3001", 30));
    }

    @Test
    public void unknownResultHasItsOwnCode() {
        assertEquals(7, PassFlowPolicy.resultCode(AttemptFailure.resultUnknown(null, null)));
        assertEquals(8, PassFlowPolicy.resultCode(AttemptFailure.credentialsUnavailable()));
        assertEquals(PassFlowResultCode.FAIL, PassFlowPolicy.resultCode(AttemptFailure.serverRejected("A-2001", 403)));
    }

    private static final String ID = "0b0f7a52-7a6e-4b7f-8a52-1c1f6b0a9d10";

    private static Map<String, String> headers(String... values) {
        Map<String, String> headers = new HashMap<>();
        for (int i = 0; i < values.length; i += 2) {
            headers.put(values[i], values[i + 1]);
        }
        return headers;
    }

    @Test
    public void headersOfTheAppAreChecked() {
        CredentialValidator validator = new CredentialValidator();

        assertNotNull(validator.check(null, CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers(), CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers("Authorization", "Bearer a.b.c"), CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers("X-Request-Id", "1"), CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers("X-Request-Id", ID, "x-request-id", ID), CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers("X-Request-Id", ID, "Bad Name", "1"), CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers("X-Request-Id", ID, null, "1"), CredentialValidator.REQUEST_ID_HEADER));

        for (String value : new String[] { null, "", " a", "a\r\nX: 1", "a\n", "\u015f" }) {
            assertEquals("X-Signature is empty or has invalid characters", validator.check(headers("X-Request-Id", ID, "X-Signature", value), CredentialValidator.REQUEST_ID_HEADER));
        }

        // A rejected answer does not use up the id, an accepted one does
        assertNull(validator.check(headers("x-request-id", ID, "Authorization", "Bearer a.b.c", "X-New-Header", "any value"), CredentialValidator.REQUEST_ID_HEADER));
        assertNotNull(validator.check(headers("X-Request-Id", ID.toUpperCase()), CredentialValidator.REQUEST_ID_HEADER));

        // Both channels share the used ids, the name of a field must match exactly
        assertNotNull(validator.check(headers("requestId", ID), CredentialValidator.REQUEST_ID_FIELD));
        String other = ID.replace('0', '1');
        assertNotNull(validator.check(headers("X-Request-Id", other), CredentialValidator.REQUEST_ID_FIELD));
        assertNotNull(validator.check(headers("requestID", other), CredentialValidator.REQUEST_ID_FIELD));
        assertNull(validator.check(headers("requestId", other), CredentialValidator.REQUEST_ID_FIELD));
    }

    @Test
    public void appVersionHasOnlyNumbers() {
        assertEquals("5.65.0", AppVersion.normalize("5.65.0-uat"));
        assertEquals("5", AppVersion.normalize("5"));
        assertNull(AppVersion.normalize("beta"));
        assertNull(AppVersion.normalize(null));
    }
}
