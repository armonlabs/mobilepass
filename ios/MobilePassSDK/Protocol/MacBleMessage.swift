//
//  MacBleMessage.swift
//  MobilePassSDK
//

import Foundation

/// Messages of the Mac+ Bluetooth protocol (sections 2-5 and 8)
enum MacBleMessage {
    
    enum MessageError: Error, Equatable {
        /// The message cannot be carried over Bluetooth, nothing has been sent
        case tooLarge(Int)
        case cryptoFailed
    }
    
    struct DeviceResult: Equatable {
        let succeeded: Bool
        let code: String?
        /// Nil when the device decided without an answer of Mac+
        let httpStatus: Int?
    }
    
    private static let infoAccess           = "macfit-ble-access-v1"
    private static let infoEmployee         = "macfit-ble-employee-v1"
    
    private static let challengeOffset      = 35
    private static let challengeLength      = 32
    private static let capabilityOffset     = 83
    private static let connectionIdLength   = 4
    private static let chunkHeaderLength    = 7
    private static let tagLength            = 32
    
    static let maxBodyLength                = 16384
    
    // MARK: Received packets
    
    /// Challenge of a device that supports the Mac+ flow, nil for every other packet
    static func readChallenge(_ packet: Data) -> Data? {
        let bytes = [UInt8](packet)
        
        guard bytes.count > capabilityOffset,
              bytes[0] == 0x02,
              Int(bytes[1]) == PacketHeaders.PROTOCOLV2.GROUP.AUTH,
              Int(bytes[2]) == PacketHeaders.PROTOCOLV2.AUTH.PUBLICKEY_CHALLENGE,
              Int(bytes[capabilityOffset]) & PacketHeaders.PROTOCOLV2.CAPABILITY.MAC_PLUS != 0 else {
            return nil
        }
        
        return Data(bytes[challengeOffset..<(challengeOffset + challengeLength)])
    }
    
    static func isResult(_ packet: Data) -> Bool {
        let bytes = [UInt8](packet.prefix(3))
        
        return bytes.count == 3
            && bytes[0] == 0x02
            && Int(bytes[1]) == PacketHeaders.PROTOCOLV2.GROUP.AUTH
            && Int(bytes[2]) == PacketHeaders.PROTOCOLV2.AUTH.MAC_PLUS_RESULT
    }
    
    /// Nil when the packet is malformed or belongs to another connection
    static func readResult(_ packet: Data, challenge: Data) -> DeviceResult? {
        let bytes = [UInt8](packet)
        
        guard isResult(packet), bytes.count >= 11,
              [PacketHeaders.PROTOCOLV2.COMMON.SUCCESS, PacketHeaders.PROTOCOLV2.COMMON.FAILURE].contains(Int(bytes[3])),
              Data(bytes[4..<8]) == connectionId(challenge) else {
            return nil
        }
        
        let httpStatus  = Int(bytes[8]) << 8 | Int(bytes[9])
        let codeEnd     = min(11 + Int(bytes[10]), bytes.count)
        let code        = String(decoding: bytes[11..<codeEnd], as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        
        return DeviceResult(succeeded: Int(bytes[3]) == PacketHeaders.PROTOCOLV2.COMMON.SUCCESS,
                            code: code.isEmpty ? nil : code,
                            httpStatus: httpStatus == 0 ? nil : httpStatus)
    }
    
    // MARK: Content
    
    /// The body is what the device sends to Mac+
    static func content(body: [String: String], memberId: String, employeeProof: String?) throws -> Data {
        var content: [String: Any] = ["body": body]
        
        if let employeeProof = employeeProof {
            content["employeeProof"] = ["memberId": memberId, "proof": employeeProof]
        }
        
        return try JSONSerialization.data(withJSONObject: content, options: [.withoutEscapingSlashes])
    }
    
    /// Proof with the registered key of the member, the device lets employees through with it while Mac+ is not reachable
    static func employeeProof(memberPrivateKey: String, devicePublicKey: String, challenge: Data, requestId: String, qrCodeId: String) -> String? {
        guard let secret = CryptoManager.shared.getSecret(privateKey: memberPrivateKey, publicKey: devicePublicKey) else {
            return nil
        }
        
        let key = CryptoManager.shared.hkdfSHA256(secret: secret, salt: challenge, info: infoEmployee, length: 32)
        return CryptoManager.shared.hmacSHA256(key: key, data: Data("\(requestId)\n\(qrCodeId)".utf8)).base64EncodedString()
    }
    
    // MARK: Sent messages
    
    /// Start message followed by the chunks. The key pair must be new for every message.
    static func encrypt(content: Data, devicePublicKey: String, challenge: Data, maxWriteLength: Int, ephemeralKey: CryptoKeyPair?) throws -> [Data] {
        let chunkLength = maxWriteLength - chunkHeaderLength
        
        // Padding always adds at least one byte
        let bodyLength = (content.count / 16 + 1) * 16 + tagLength
        
        guard bodyLength <= maxBodyLength, chunkLength > 0 else {
            throw MessageError.tooLarge(bodyLength)
        }
        
        guard let ephemeralKey = ephemeralKey,
              let ephemeralPublicKey = Data(base64Encoded: ephemeralKey.publicKey),
              let secret = CryptoManager.shared.getSecret(privateKey: ephemeralKey.privateKey, publicKey: devicePublicKey) else {
            throw MessageError.cryptoFailed
        }
        
        let keys = [UInt8](CryptoManager.shared.hkdfSHA256(secret: secret, salt: challenge, info: infoAccess, length: 80))
        
        var start = Data([0x01, UInt8(PacketHeaders.PROTOCOLV2.AUTH.MAC_PLUS_START), UInt8(PacketHeaders.PLATFORM_IOS), 0x01])
        start.append(connectionId(challenge))
        start.append(contentsOf: [UInt8(bodyLength >> 8), UInt8(bodyLength & 0xff)])
        start.append(ephemeralPublicKey)
        
        guard let ciphertext = try CryptoManager.shared.encodeWithSHA(key: Data(keys[0..<32]), iv: Data(keys[64..<80]), data: content) else {
            throw MessageError.cryptoFailed
        }
        
        let body = [UInt8](ciphertext + CryptoManager.shared.hmacSHA256(key: Data(keys[32..<64]), data: start + ciphertext))
        var frames = [start]
        
        for (sequence, offset) in stride(from: 0, to: body.count, by: chunkLength).enumerated() {
            var chunk = Data([0x01, UInt8(PacketHeaders.PROTOCOLV2.AUTH.MAC_PLUS_CHUNK)])
            chunk.append(connectionId(challenge))
            // One byte, continues from 0 after 255
            chunk.append(UInt8(truncatingIfNeeded: sequence))
            chunk.append(contentsOf: body[offset..<min(offset + chunkLength, body.count)])
            frames.append(chunk)
        }
        
        return frames
    }
    
    private static func connectionId(_ challenge: Data) -> Data {
        return Data(challenge.prefix(connectionIdLength))
    }
}
