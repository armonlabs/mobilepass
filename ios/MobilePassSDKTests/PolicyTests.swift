import XCTest
@testable import MobilePassSDK

class PolicyTests: XCTestCase {
    
    private func canTryOther(_ failure: AttemptFailure) -> Bool {
        return PassFlowPolicy.canTryOtherMethod(after: failure)
    }
    
    func testOtherMethodIsTriedOnlyWhenNothingWasProcessed() {
        XCTAssertTrue(canTryOther(.notSent))
        XCTAssertTrue(canTryOther(.credentialsUnavailable))
        XCTAssertFalse(canTryOther(.resultUnknown(code: nil, httpStatus: nil)))
        
        XCTAssertTrue(canTryOther(.deviceRejected(code: "A-4001", httpStatus: nil)))
        XCTAssertTrue(canTryOther(.deviceRejected(code: "A-5006", httpStatus: nil)))
        XCTAssertFalse(canTryOther(.deviceRejected(code: "A-5005", httpStatus: nil)))
        // The same code means a refused token with 400 and an unknown member with 200
        XCTAssertTrue(canTryOther(.deviceRejected(code: "INVALID_MEMBER", httpStatus: 400)))
        XCTAssertFalse(canTryOther(.deviceRejected(code: "INVALID_MEMBER", httpStatus: 200)))
        for code in ["A-5005", "A-3001", "A-6001", "A-2001", "B-1001", "X-9999", nil] {
            XCTAssertFalse(canTryOther(.deviceRejected(code: code, httpStatus: 200)), code ?? "nil")
        }
        
        for code in ["A-3002", "A-4001", "A-4002", "A-6001", "INVALID_SIGNATURE", nil] {
            XCTAssertFalse(canTryOther(.serverRejected(code: code, httpStatus: 403)), code ?? "nil")
        }
    }
    
    func testPreviousDevicesKeepTheirRulesExceptRejections() {
        for reason in [31, 41, 42, 43, 45, 46] {
            XCTAssertFalse(canTryOther(.legacyDeviceRejected(code: nil, reason: reason)), "\(reason)")
        }
        
        for reason in [30, 40, 44] {
            XCTAssertTrue(canTryOther(.legacyDeviceRejected(code: nil, reason: reason)), "\(reason)")
        }
        
        XCTAssertFalse(canTryOther(.legacyDeviceRejected(code: "B-1001", reason: 30)))
        XCTAssertFalse(canTryOther(.legacyDeviceRejected(code: "C-1001", reason: 30)))
        XCTAssertFalse(canTryOther(.legacyDeviceRejected(code: "A-2001", reason: 30)))
        XCTAssertTrue(canTryOther(.legacyDeviceRejected(code: "A-3001", reason: 30)))
    }
    
    func testUnknownResultHasItsOwnCode() {
        XCTAssertEqual(PassFlowPolicy.resultCode(for: .resultUnknown(code: nil, httpStatus: nil)).rawValue, 7)
        XCTAssertEqual(PassFlowPolicy.resultCode(for: .credentialsUnavailable).rawValue, 8)
        XCTAssertEqual(PassFlowPolicy.resultCode(for: .serverRejected(code: "A-2001", httpStatus: 403)), .FAIL)
    }
    
    func testHeadersOfTheAppAreChecked() {
        let id = "0b0f7a52-7a6e-4b7f-8a52-1c1f6b0a9d10"
        let validator = CredentialValidator()
        
        XCTAssertNotNil(validator.check([:], requestIdName: "X-Request-Id"))
        XCTAssertNotNil(validator.check(["Authorization": "Bearer a.b.c"], requestIdName: "X-Request-Id"))
        XCTAssertNotNil(validator.check(["X-Request-Id": "1"], requestIdName: "X-Request-Id"))
        XCTAssertNotNil(validator.check(["X-Request-Id": id, "x-request-id": id], requestIdName: "X-Request-Id"))
        XCTAssertNotNil(validator.check(["X-Request-Id": id, "Bad Name": "1"], requestIdName: "X-Request-Id"))
        
        for value in ["", " a", "a\r\nX: 1", "a\n", "ş"] {
            let problem = validator.check(["X-Request-Id": id, "X-Signature": value], requestIdName: "X-Request-Id")
            XCTAssertEqual(problem, "X-Signature is empty or has invalid characters")
        }
        
        // A rejected answer does not use up the id, an accepted one does
        XCTAssertNil(validator.check(["x-request-id": id, "Authorization": "Bearer a.b.c", "X-New-Header": "any value"], requestIdName: "X-Request-Id"))
        XCTAssertNotNil(validator.check(["X-Request-Id": id.uppercased()], requestIdName: "X-Request-Id"))
        
        // Both channels share the used ids, the name of a field must match exactly
        XCTAssertNotNil(validator.check(["requestId": id], requestIdName: "requestId"))
        let other = id.replacingOccurrences(of: "0", with: "1")
        XCTAssertNotNil(validator.check(["X-Request-Id": other], requestIdName: "requestId"))
        XCTAssertNotNil(validator.check(["requestID": other], requestIdName: "requestId"))
        XCTAssertNil(validator.check(["requestId": other], requestIdName: "requestId"))
    }
    
    func testHeadersOfTheAppAreNotChanged() {
        let sdkHeaders = MacRequest.sdkHeaders(sdkVersion: "3.0.0", appVersion: "5.65.0", installationId: "", language: "tr")
        XCTAssertEqual(sdkHeaders, ["x-armon-sdk-version": "3.0.0", "x-os": "iOS", "accept-language": "tr", "x-app-version": "5.65.0"])
        
        XCTAssertEqual(MacRequest.merge(appHeaders: ["X-Signature": "s", "X-App-Version": "6"], sdkHeaders: sdkHeaders),
                       ["X-Signature": "s", "X-App-Version": "6", "x-armon-sdk-version": "3.0.0", "x-os": "iOS", "accept-language": "tr"])
    }
    
    func testBluetoothRequestIsDescribedAsTheDeviceSendsIt() {
        let id = "766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23"
        let request = MacRequest.bluetoothAccess(qrCodeId: id)!
        
        XCTAssertEqual(request.method, "POST")
        XCTAssertEqual(request.path, "/integrations/armon/ble/access")
        XCTAssertNil(request.query)
        XCTAssertEqual(request.body, "{\"qrCodeId\":\"\(id)\"}")
        XCTAssertNil(MacRequest.bluetoothAccess(qrCodeId: "1"))
        
        XCTAssertEqual(MacRequest.bluetoothBody(appFields: ["memberToken": "a.b.c", "appVersion": "6", "qrCodeId": "other"], qrCodeId: id,
                                                sdkVersion: "3.0.0", appVersion: "5.65.0", installationId: "installation"),
                       ["memberToken": "a.b.c", "appVersion": "6", "qrCodeId": id, "sdkVersion": "3.0.0", "os": "iOS", "installationId": "installation"])
        // An empty value would be refused by the device
        XCTAssertEqual(MacRequest.bluetoothBody(appFields: [:], qrCodeId: id, sdkVersion: "3.0.0", appVersion: nil, installationId: ""),
                       ["qrCodeId": id, "sdkVersion": "3.0.0", "os": "iOS"])
    }
    
    func testAppVersionHasOnlyNumbers() {
        XCTAssertEqual(AppVersion.normalize("5.65.0-uat"), "5.65.0")
        XCTAssertEqual(AppVersion.normalize("5"), "5")
        XCTAssertNil(AppVersion.normalize("beta"))
        XCTAssertNil(AppVersion.normalize(nil))
    }
    
    func testErrorBodyIsOptional() {
        let coded = MacRequest.rejected(status: 403, body: Data("{\"code\":\"X-1234\",\"message\":\"m\"}".utf8))
        XCTAssertEqual(coded.failure, .serverRejected(code: "X-1234", httpStatus: 403))
        XCTAssertEqual(coded.status, 403)
        
        for body in [nil, Data(), Data("<html>".utf8), Data("[]".utf8)] {
            XCTAssertEqual(MacRequest.rejected(status: 502, body: body).failure, .serverRejected(code: nil, httpStatus: 502))
        }
        
        XCTAssertEqual(MacRequest.rejected(status: 409, body: Data("{\"code\":\"REPLAYED_REQUEST\"}".utf8)).failure, .resultUnknown(code: "REPLAYED_REQUEST", httpStatus: 409))
    }
    
    func testOnlyCertainCausesMeanNotSent() {
        for code in [URLError.Code.notConnectedToInternet, .cannotFindHost, .cannotConnectToHost, .serverCertificateUntrusted] {
            XCTAssertEqual(MacRequest.withoutAnswer(URLError(code)).failure, .notSent)
        }
        
        for error in [URLError(.timedOut), URLError(.networkConnectionLost), nil] as [Error?] {
            XCTAssertEqual(MacRequest.withoutAnswer(error).failure, .resultUnknown(code: nil, httpStatus: nil))
        }
    }
}
