package com.armongate.mobilepasssdk.service;

import com.armongate.mobilepasssdk.flow.AttemptFailure;
import com.armongate.mobilepasssdk.model.MobilePassRequest;
import com.armongate.mobilepasssdk.model.RequestError;

import org.junit.Test;

import java.io.EOFException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;

import static org.junit.Assert.*;

public class MacRequestTest {

    @Test
    public void headersOfTheAppAreNotChanged() {
        Map<String, String> sdkHeaders = MacRequest.sdkHeaders("3.0.0", "5.65.0", "", "tr");
        assertEquals("3.0.0", sdkHeaders.get("x-armon-sdk-version"));
        assertEquals("Android", sdkHeaders.get("x-os"));
        assertEquals("tr", sdkHeaders.get("accept-language"));
        assertEquals("5.65.0", sdkHeaders.get("x-app-version"));
        assertEquals(4, sdkHeaders.size());

        Map<String, String> appHeaders = new HashMap<>();
        appHeaders.put("X-Signature", "s");
        appHeaders.put("X-App-Version", "6");

        Map<String, String> headers = MacRequest.merge(appHeaders, sdkHeaders);
        assertEquals("s", headers.get("X-Signature"));
        assertEquals("6", headers.get("X-App-Version"));
        assertFalse(headers.containsKey("x-app-version"));
        assertEquals("3.0.0", headers.get("x-armon-sdk-version"));
        assertEquals(5, headers.size());
        assertEquals(2, appHeaders.size());
    }

    @Test
    public void bodyKeepsTheIdAsItIs() {
        assertEquals("{\"qrCodeId\":\"766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23\"}", MacRequest.accessBody("766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23"));
        assertNull(MacRequest.accessBody("1\"}"));
        assertNull(MacRequest.accessBody(null));
        assertNull(MacRequest.bluetoothAccess("1"));
    }

    @Test
    public void bluetoothRequestIsDescribedAsTheDeviceSendsIt() throws Exception {
        MobilePassRequest request = MacRequest.bluetoothAccess("766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23");
        assertEquals("POST", request.method);
        assertEquals("/integrations/armon/ble/access", request.path);
        assertNull(request.query);
        assertEquals("{\"qrCodeId\":\"766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23\"}", request.body);

        assertEquals("", new MobilePassRequest("GET", "/armon/listAccessPointsRequest", "t=1", null).body);
    }

    @Test
    public void fieldsOfTheAppAreNotChanged() {
        Map<String, String> fields = new HashMap<>();
        fields.put("memberToken", "a.b.c");
        fields.put("appVersion", "6");
        fields.put("qrCodeId", "other");

        Map<String, String> body = MacRequest.bluetoothBody(fields, "id-1", "3.0.0", "5.65.0", "installation");
        assertEquals("a.b.c", body.get("memberToken"));
        assertEquals("6", body.get("appVersion"));
        assertEquals("id-1", body.get("qrCodeId"));
        assertEquals("3.0.0", body.get("sdkVersion"));
        assertEquals("Android", body.get("os"));
        assertEquals("installation", body.get("installationId"));
        assertEquals(6, body.size());

        // An empty value would be refused by the device
        assertFalse(MacRequest.bluetoothBody(fields, "id-1", "3.0.0", null, "").containsKey("installationId"));
    }

    @Test
    public void errorBodyIsOptional() throws Exception {
        RequestError coded = MacRequest.rejected(403, "{\"code\":\"X-1234\",\"message\":\"m\"}".getBytes("UTF-8"));
        assertEquals(AttemptFailure.Kind.SERVER_REJECTED, coded.failure.kind);
        assertEquals("X-1234", coded.failure.code);
        assertEquals(Integer.valueOf(403), coded.failure.httpStatus);
        assertEquals(403, coded.httpStatus);

        for (byte[] body : new byte[][] { null, new byte[0], "<html>".getBytes("UTF-8"), "[]".getBytes("UTF-8") }) {
            RequestError error = MacRequest.rejected(502, body);
            assertEquals(AttemptFailure.Kind.SERVER_REJECTED, error.failure.kind);
            assertNull(error.failure.code);
        }

        assertEquals(AttemptFailure.Kind.RESULT_UNKNOWN, MacRequest.rejected(409, "{\"code\":\"REPLAYED_REQUEST\"}".getBytes("UTF-8")).failure.kind);
    }

    @Test
    public void onlyCertainCausesMeanNotSent() {
        for (Throwable cause : new Throwable[] { new UnknownHostException(), new ConnectException(), new SSLHandshakeException("") }) {
            assertEquals(AttemptFailure.Kind.NOT_SENT, MacRequest.withoutAnswer(new Exception(cause)).failure.kind);
        }

        for (Throwable cause : new Throwable[] { new SocketTimeoutException(), new EOFException(), new SSLException("") }) {
            assertEquals(AttemptFailure.Kind.RESULT_UNKNOWN, MacRequest.withoutAnswer(new Exception(cause)).failure.kind);
        }

        assertEquals(AttemptFailure.Kind.RESULT_UNKNOWN, MacRequest.withoutAnswer(null).failure.kind);
    }
}
