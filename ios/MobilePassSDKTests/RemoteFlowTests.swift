import XCTest
@testable import MobilePassSDK

/// Answers the requests of the SDK without a server
private class StubServer: URLProtocol {
    static var handler: ((URLRequest, String?) -> Result<(Int, String), URLError>)!
    static var requests: [(request: URLRequest, body: String?)] = []
    
    override class func canInit(with request: URLRequest) -> Bool { return true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { return request }
    override func stopLoading() { }
    
    override func startLoading() {
        let request = self.request
        let body = request.httpBodyStream.map(StubServer.read)
        
        DispatchQueue.main.async {
            StubServer.requests.append((request, body))
            
            switch StubServer.handler(request, body) {
            case .success(let (status, content)):
                self.client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
                self.client?.urlProtocol(self, didLoad: Data(content.utf8))
                self.client?.urlProtocolDidFinishLoading(self)
            case .failure(let error):
                self.client?.urlProtocol(self, didFailWithError: error)
            }
        }
    }
    
    private static func read(_ stream: InputStream) -> String {
        stream.open()
        defer { stream.close() }
        
        var result = Data(), buffer = [UInt8](repeating: 0, count: 4096)
        while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 {
            result.append(contentsOf: buffer[0..<count])
        }
        return String(decoding: result, as: UTF8.self)
    }
}

private class Provider: MobilePassCredentialProvider {
    var fails = false
    /// By request id
    var signed: [String: MobilePassRequest] = [:]
    var bluetoothRequests: [MobilePassRequest] = []
    
    func bluetoothFields(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void) {
        bluetoothRequests.append(request)
        completion(.failure(URLError(.userAuthenticationRequired)))
    }
    
    func headers(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void) {
        XCTAssertTrue(Thread.isMainThread)
        
        guard !fails else {
            completion(.failure(URLError(.userAuthenticationRequired)))
            return
        }
        
        let headers = ["Authorization": "Bearer token", "X-Request-Id": UUID().uuidString, "X-Request-Time": "2026-12-28T10:30:00Z",
                       "X-Device-Key-Id": "key-1", "X-Signature": "YWJj", "X-Any-Header": "kept as it is"]
        signed[headers["X-Request-Id"]!] = request
        // Second answer must be ignored
        DispatchQueue.global().async { completion(.success(headers)); completion(.success(headers)) }
    }
}

private class Listener: MobilePassDelegate {
    var onSynced: (() -> Void)?
    var onResult: ((PassFlowResult) -> Void)?
    var onState: ((Int) -> Void)?
    var logs: [String] = []
    
    func onLogReceived(log: LogItem) { logs.append(log.message) }
    func onMemberIdChanged() { }
    func onSyncMemberIdCompleted(success: Bool, statusCode: Int?) { }
    func onQRCodesSyncStateChanged(state: QRCodesSyncState) {
        if case .syncCompleted(let synced, _) = state, synced { onSynced?(); onSynced = nil }
    }
    func onPermissionRequired(type: NeedPermissionType) { }
    func onLocationVerificationRequired(requirement: LocationRequirement) { }
    func onPassFlowStateChanged(state: PassFlowStateUpdate) {
        switch state {
        case .completed(let result): onResult?(result)
        case .stateChanged(let state, _): onState?(state)
        }
    }
}

/// Runs initialization, synchronization and the remote pass through the public interface
class RemoteFlowTests: XCTestCase {
    
    private let qrCodeId = "766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23"
    private let provider = Provider()
    private let listener = Listener()
    private var pass: MobilePass!
    
    override func setUpWithError() throws {
        continueAfterFailure = false
    }
    
    override func setUp() {
        for key in UserDefaults.standard.dictionaryRepresentation().keys where key.hasPrefix("armon_mobilepass") {
            UserDefaults.standard.removeObject(forKey: key)
        }
        
        StorageManager.shared.testSecureValues = [:]
        
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubServer.self]
        BaseService.shared.useSession(configuration: configuration)
        StubServer.requests = []
    }
    
    /// Trigger type 4 is remote and then Bluetooth
    private func start(access: @escaping () -> Result<(Int, String), URLError>) {
        StubServer.handler = { request, _ in
            switch request.url!.path {
            case "/base/armon/listAccessPointsRequest":
                return .success((200, """
                {"p":{"t":100,"s":0,"c":1},"i":[{"i":"ap-1","t":[{"i":"d-1","p":"AA=="}],"c":{"i":"club-1","n":"Club"},
                "q":[{"q":"rq/11111111-1111-1111-1111-111111111111","i":"\(self.qrCodeId)","r":1,"d":1,"h":"HW","t":\(QRTriggerType.RemoteThenBluetooth.rawValue)}]}]}
                """))
            case "/base/armon/access":
                return access()
            default:
                return .success((204, ""))
            }
        }
        
        let synced = expectation(description: "list is synchronized")
        listener.onSynced = { synced.fulfill() }
        
        pass = MobilePass(config: Configuration(memberId: "member-42", serverUrl: "https://example.test/base/", credentialProvider: provider,
                                                barcode: "barcode-42", installationId: "installation-42", language: "tr-TR", connectionTimeout: nil,
                                                locationVerificationTimeout: nil, continueWithoutBLE: true, logLevel: .Debug, delegate: listener))
        wait(for: [synced], timeout: 3)
    }
    
    private func scan() -> PassFlowResult? {
        let completed = expectation(description: "flow is completed")
        var result: PassFlowResult?
        listener.onResult = { [listener] in result = $0; listener.onResult = nil; completed.fulfill() }
        
        XCTAssertTrue(pass.processQRCode(data: "https://app.armongate.com/rq/11111111-1111-1111-1111-111111111111").isValid)
        wait(for: [completed], timeout: 3)
        return result
    }
    
    /// There is no Bluetooth on the simulator, so the flow is followed only until it is chosen
    private func scanUntilBluetooth() -> [Int] {
        let reached = expectation(description: "Bluetooth is chosen")
        var states: [Int] = []
        listener.onState = {
            states.append($0)
            if $0 == PassFlowStateCode.PROCESS_ACTION_BLUETOOTH.rawValue { reached.fulfill() }
        }
        
        XCTAssertTrue(pass.processQRCode(data: "https://app.armongate.com/rq/11111111-1111-1111-1111-111111111111").isValid)
        wait(for: [reached], timeout: 3)
        listener.onState = nil
        pass.cancelFlow()
        return states
    }
    
    private var accessRequests: [(request: URLRequest, body: String?)] {
        return StubServer.requests.filter { $0.request.url!.path.hasSuffix("/armon/access") }
    }
    
    func testSuccessfulPass() {
        start { .success((200, "{\"code\":\"A-1001\",\"message\":\"Hoş geldiniz\"}")) }
        let result = scan()
        
        XCTAssertEqual(result?.result, PassFlowResultCode.SUCCESS.rawValue)
        XCTAssertEqual(result?.code, "A-1001")
        XCTAssertEqual(result?.httpStatus, 200)
        XCTAssertNil(result?.message)
        
        XCTAssertEqual(accessRequests.count, 1)
        let sent = accessRequests[0]
        XCTAssertEqual(sent.body, "{\"qrCodeId\":\"\(qrCodeId)\"}")
        XCTAssertEqual(sent.request.timeoutInterval, 60)
        
        let headers = sent.request.allHTTPHeaderFields!
        XCTAssertEqual(headers["Authorization"], "Bearer token")
        XCTAssertEqual(headers["X-Device-Key-Id"], "key-1")
        XCTAssertEqual(headers["X-Any-Header"], "kept as it is")
        XCTAssertEqual(headers["Content-Type"], "application/json")
        XCTAssertEqual(headers["x-armon-sdk-version"], "3.0.0-rc.3")
        XCTAssertEqual(headers["x-os"], "iOS")
        XCTAssertEqual(headers["x-mobkit-deviceid"], "installation-42")
        XCTAssertFalse(headers.keys.contains { $0.lowercased().hasPrefix("mobilepass-") })
        
        // The app signs exactly what is sent
        for sent in StubServer.requests {
            // A late request of the previous test has another provider
            guard let signed = provider.signed[sent.request.value(forHTTPHeaderField: "X-Request-Id")!] else { continue }
            
            XCTAssertEqual(signed.method, sent.request.httpMethod)
            XCTAssertEqual("/base" + signed.path, sent.request.url!.path)
            XCTAssertEqual(signed.query, sent.request.url!.query)
            XCTAssertEqual(signed.body, sent.body ?? "")
        }
        XCTAssertEqual(provider.signed[headers["X-Request-Id"]!]?.path, "/armon/access")
        XCTAssertEqual(provider.signed.values.first { $0.path == "/armon/listAccessPointsRequest" }?.query, "t=100&s=0")
        XCTAssertTrue(provider.bluetoothRequests.isEmpty)
        
        // Every request has its own headers
        let ids = StubServer.requests.map { $0.request.value(forHTTPHeaderField: "X-Request-Id")! }
        XCTAssertEqual(Set(ids).count, ids.count)
    }
    
    func testRejectionIsNotRetriedOverBluetooth() {
        start { .success((403, "{\"code\":\"Z-77\",\"message\":\"m\"}")) }
        let result = scan()
        
        XCTAssertEqual(result?.result, PassFlowResultCode.FAIL.rawValue)
        XCTAssertEqual(result?.code, "Z-77")
        XCTAssertEqual(result?.httpStatus, 403)
        XCTAssertNil(result?.message)
        XCTAssertFalse(result!.states.contains { $0.state == PassFlowStateCode.PROCESS_ACTION_BLUETOOTH.rawValue })
        XCTAssertEqual(accessRequests.count, 1)
    }
    
    func testTimeoutIsReportedAsUnknown() {
        start { .failure(URLError(.timedOut)) }
        let result = scan()
        
        XCTAssertEqual(result?.result, PassFlowResultCode.FAIL_RESULT_UNKNOWN.rawValue)
        XCTAssertFalse(result!.states.contains { $0.state == PassFlowStateCode.PROCESS_ACTION_BLUETOOTH.rawValue })
        XCTAssertEqual(accessRequests.count, 1)
    }
    
    func testOtherMethodIsTriedWithoutConnection() {
        start { .failure(URLError(.notConnectedToInternet)) }
        
        XCTAssertTrue(scanUntilBluetooth().contains(PassFlowStateCode.RUN_ACTION_REMOTE_ACCESS_NO_NETWORK.rawValue))
    }
    
    func testNothingIsSentWithoutCredentials() {
        start { .success((200, "")) }
        provider.fails = true
        
        XCTAssertTrue(scanUntilBluetooth().contains(PassFlowStateCode.RUN_ACTION_CREDENTIALS_UNAVAILABLE.rawValue))
        XCTAssertTrue(accessRequests.isEmpty)
    }
    
    func testLateAnswerDoesNotCompleteTheNextFlow() {
        start { .success((200, "{\"code\":\"A-1001\"}")) }
        
        var results: [PassFlowResult] = []
        listener.onResult = { results.append($0) }
        
        _ = pass.processQRCode(data: "https://app.armongate.com/rq/11111111-1111-1111-1111-111111111111")
        pass.cancelFlow()
        RunLoop.main.run(until: Date().addingTimeInterval(1))
        
        XCTAssertEqual(results.map { $0.result }, [PassFlowResultCode.CANCEL.rawValue])
    }
    
    func testChangedListIsDownloadedAgain() {
        start { .success((200, "")) }
        XCTAssertNotNil(ListStorage.load())
        
        let changed = UserDefaults.standard.string(forKey: StorageKeys.LIST_ACCESSPOINTS)!.replacingOccurrences(of: "AA==", with: "BB==")
        UserDefaults.standard.set(changed, forKey: StorageKeys.LIST_ACCESSPOINTS)
        
        XCTAssertNil(ListStorage.load())
        XCTAssertNil(UserDefaults.standard.string(forKey: StorageKeys.LIST_VERSION))
    }
    
    func testPersonalDataIsNotLogged() {
        start { .success((200, "{\"code\":\"A-1001\"}")) }
        _ = scan()
        _ = pass.processQRCode(data: "https://example.test/private-content")
        RunLoop.main.run(until: Date().addingTimeInterval(0.5))
        
        XCTAssertFalse(listener.logs.isEmpty)
        for value in ["token", "YWJj", "member-42", "barcode-42", "installation-42", "private-content"] {
            XCTAssertFalse(listener.logs.contains { $0.contains(value) }, value)
        }
        
        // What is needed to follow a pass afterwards
        for value in ["SDK Version: 3.0.0-rc.3", "App provided credentials for /armon/access", "New POST request to /armon/access, request: ",
                      "Request to /armon/access completed, status: 200", "Pass flow is completed, result: 2, method: Remote, code: A-1001, status: 200"] {
            XCTAssertTrue(listener.logs.contains { $0.contains(value) }, value)
        }
    }
}
