import XCTest
@testable import MobilePassSDK

/// Values shared with the Android tests
enum Vectors {
    static func load(_ section: String) throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../testdata/ble-vectors.json").standardizedFileURL
        let json = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
        return json[section] as! [String: Any]
    }
    
    static func hex(_ value: Any?) -> Data {
        return (value as! String).data(using: .hexadecimal)!
    }
}

class ProtocolTests: XCTestCase {
    
    private var v: [String: Any] = [:]
    private var challenge = Data()
    private var devicePublicKey = ""
    private var key: CryptoKeyPair!
    
    override func setUpWithError() throws {
        v = try Vectors.load("macPlus")
        challenge = Vectors.hex(v["challenge"])
        devicePublicKey = Vectors.hex(v["devicePublicKey"]).base64EncodedString()
        
        let publicKey = Vectors.hex(v["ephemeralPublicKey"])
        key = CryptoKeyPair(publicKey: publicKey.base64EncodedString(),
                            privateKey: (publicKey + Vectors.hex(v["ephemeralPrivateKey"])).base64EncodedString())
    }
    
    private func encrypt(_ length: Int, _ maxWriteLength: Int) throws -> [Data] {
        return try MacBleMessage.encrypt(content: Data(count: length), devicePublicKey: devicePublicKey, challenge: challenge, maxWriteLength: maxWriteLength, ephemeralKey: key)
    }
    
    func testDocumentExampleMatchesByteForByte() throws {
        let secret = CryptoManager.shared.getSecret(privateKey: key.privateKey, publicKey: devicePublicKey)!
        XCTAssertEqual(secret, Vectors.hex(v["sharedSecret"]))
        XCTAssertEqual(CryptoManager.shared.hkdfSHA256(secret: secret, salt: challenge, info: "macfit-ble-access-v1", length: 80),
                       Vectors.hex(v["encryptionKey"]) + Vectors.hex(v["macKey"]) + Vectors.hex(v["iv"]))
        
        let frames = try MacBleMessage.encrypt(content: Data((v["plaintext"] as! String).utf8), devicePublicKey: devicePublicKey,
                                               challenge: challenge, maxWriteLength: 182, ephemeralKey: key)
        XCTAssertEqual(frames, [Vectors.hex(v["start"]), Vectors.hex(v["chunk"])])
    }
    
    func testBodyIsSplitByWriteLength() throws {
        let frames = try encrypt(1000, 182)
        let chunks = frames.dropFirst()
        
        XCTAssertTrue(chunks.allSatisfy { $0.count <= 182 })
        XCTAssertEqual(chunks.map { Int([UInt8]($0)[6]) }, Array(0..<chunks.count))
        XCTAssertEqual(chunks.reduce(0) { $0 + $1.count - 7 }, 1008 + 32)
        XCTAssertEqual([UInt8](frames[0])[8...9], [UInt8(1040 >> 8), UInt8(1040 & 0xff)])
    }
    
    func testLimitsOfTheProtocolAreChecked() throws {
        XCTAssertNoThrow(try encrypt(16351, 182))
        XCTAssertThrowsError(try encrypt(16352, 182))
        XCTAssertThrowsError(try encrypt(10, 7))
    }
    
    func testSequenceContinuesFromZeroAfter255() throws {
        // Largest message with the smallest write length, 13 bytes in a chunk
        let frames = try encrypt(16351, 20)
        let chunks = frames.dropFirst()
        
        XCTAssertEqual(chunks.count, 1261)
        XCTAssertEqual(chunks.map { Int([UInt8]($0)[6]) }, (0..<1261).map { $0 % 256 })
        XCTAssertEqual(chunks.reduce(0) { $0 + $1.count - 7 }, 16384)
        XCTAssertEqual([UInt8](frames[0])[8...9], [UInt8(16384 >> 8), UInt8(16384 & 0xff)])
    }
    
    func testGeneratedKeysAreNewAndUsable() throws {
        let first = CryptoManager.shared.generateKeyPair()!, second = CryptoManager.shared.generateKeyPair()!
        
        XCTAssertNotEqual(first.publicKey, second.publicKey)
        XCTAssertEqual(CryptoManager.shared.getSecret(privateKey: first.privateKey, publicKey: second.publicKey),
                       CryptoManager.shared.getSecret(privateKey: second.privateKey, publicKey: first.publicKey))
    }
    
    func testEmployeeProofMatches() {
        XCTAssertEqual(MacBleMessage.employeeProof(memberPrivateKey: key.privateKey, devicePublicKey: devicePublicKey, challenge: challenge,
                                                   requestId: v["requestId"] as! String, qrCodeId: v["qrCodeId"] as! String),
                       v["employeeProof"] as? String)
    }
    
    func testContentCarriesTheRequestUntouched() throws {
        let body = ["memberToken": "a.b=c", "signature": "ab/+c==", "qrCodeId": "766D6C5A-3b1e-4c8f-9a52-0d7e4b6f1c23"]
        XCTAssertNil(MacRequest.accessBody(qrCodeId: "1\"}"))
        
        let data = try MacBleMessage.content(body: body, memberId: "42", employeeProof: "p/+=")
        XCTAssertEqual(try JSONSerialization.jsonObject(with: data) as? NSDictionary,
                       ["body": body, "employeeProof": ["memberId": "42", "proof": "p/+="]] as NSDictionary)
        
        let withoutProof = try MacBleMessage.content(body: body, memberId: "42", employeeProof: nil)
        XCTAssertEqual(try JSONSerialization.jsonObject(with: withoutProof) as? NSDictionary, ["body": body] as NSDictionary)
    }
    
    func testCapabilityBitSelectsTheFlow() {
        var packet = Data([0x02, 0x01, 0x01]) + Data(count: 32) + challenge + Data(count: 16)
        XCTAssertNil(MacBleMessage.readChallenge(packet))
        XCTAssertNil(MacBleMessage.readChallenge(packet + Data([0x01])))
        packet.append(0x03)
        XCTAssertEqual(MacBleMessage.readChallenge(packet), challenge)
    }
    
    func testResultIsParsed() {
        func read(_ hex: String) -> MacBleMessage.DeviceResult? {
            return MacBleMessage.readResult(hex.data(using: .hexadecimal)!, challenge: challenge)
        }
        
        XCTAssertEqual(read("02010c2000010203019006412d34303031"), .init(succeeded: false, code: "A-4001", httpStatus: 400))
        XCTAssertEqual(read("02010c2100010203000000"), .init(succeeded: true, code: nil, httpStatus: nil))
        
        // Another connection, unknown state, incomplete packet
        XCTAssertNil(read("02010c2100010204000000"))
        XCTAssertNil(read("02010c2200010203000000"))
        XCTAssertNil(read("02010c21000102030000"))
    }
    
    func testInterruptionDependsOnTheLastPart() {
        let transfer = MacBleTransfer(challenge: challenge)
        XCTAssertEqual(transfer.interruption, .notSent)
        
        transfer.start(frames: [Data(count: 1), Data(count: 2)])
        XCTAssertEqual(transfer.next()?.count, 1)
        XCTAssertEqual(transfer.interruption, .notSent)
        XCTAssertEqual(transfer.next()?.count, 2)
        XCTAssertEqual(transfer.interruption, .resultUnknown(code: nil, httpStatus: nil))
        XCTAssertNil(transfer.next())
    }
    
    func testChangedListIsDetected() {
        let key = Data(count: 32)
        let seal = ListSeal.create(key: key, qrCodes: "[1]", accessPoints: "[2]")
        
        XCTAssertTrue(ListSeal.isValid(key: key, qrCodes: "[1]", accessPoints: "[2]", seal: seal))
        XCTAssertFalse(ListSeal.isValid(key: key, qrCodes: "[1]", accessPoints: "[3]", seal: seal))
        XCTAssertFalse(ListSeal.isValid(key: key, qrCodes: "[1][", accessPoints: "2]", seal: seal))
        XCTAssertFalse(ListSeal.isValid(key: key, qrCodes: "[1]", accessPoints: "[2]", seal: ""))
    }
    
    /// Devices without the Mac+ capability must receive exactly what 2.3.0 sent
    func testLegacyPacketsAreUnchanged() throws {
        let legacy = try Vectors.load("legacy")
        let secret = CryptoManager.shared.getSecret(privateKey: key.privateKey, publicKey: devicePublicKey)!
        let encrypted = CryptoManager.shared.encodeWithSHA256(plainData: Vectors.hex(legacy["iv"]) + secret)
        
        for item in legacy["cases"] as! [[String: Any]] {
            let configuration = BLEScanConfiguration(devices: [],
                                                     userId: legacy["memberId"] as! String,
                                                     userBarcode: item["barcode"] as! String,
                                                     qrCodeId: legacy["qrCodeId"] as! String,
                                                     direction: legacy["direction"] as! Int,
                                                     hardwareId: legacy["hardwareId"] as! String,
                                                     relayNumber: legacy["relayNumber"] as! Int,
                                                     language: Language.normalized(item["language"] as? String))
            
            XCTAssertEqual(LegacyChallengeResponse.build(configuration: configuration,
                                                         installationId: item["installationId"] as? String,
                                                         supportsResultCode: item["supportsResultCode"] as! Bool,
                                                         encryptedResponse: encrypted),
                           Vectors.hex(item["ios"]), item["name"] as! String)
        }
    }
}
