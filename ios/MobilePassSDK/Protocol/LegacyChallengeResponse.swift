//
//  LegacyChallengeResponse.swift
//  MobilePassSDK
//

import Foundation

/// Challenge responses for devices without the Mac+ capability (0x05 - 0x08).
///
/// Moved out of BluetoothManager without a change in the bytes, see the packets
/// captured from 2.3.0 in testdata/ble-vectors.json.
enum LegacyChallengeResponse {
    
    static func build(configuration: BLEScanConfiguration, installationId: String?, supportsResultCode: Bool, encryptedResponse: Data) -> Data {
        if configuration.dataUserBarcode.isEmpty {
            // Direction challenge has no result code variant
            return direction(configuration: configuration, encryptedResponse: encryptedResponse)
        }
        
        return macfit(configuration: configuration, installationId: installationId ?? "", supportsResultCode: supportsResultCode, encryptedResponse: encryptedResponse)
    }
    
    private static func direction(configuration: BLEScanConfiguration, encryptedResponse: Data) -> Data {
        var resultData = Data([
            UInt8(PacketHeaders.PROTOCOLV2.GROUP.AUTH),
            UInt8(PacketHeaders.PROTOCOLV2.AUTH.DIRECTION_CHALLENGE),
            UInt8(PacketHeaders.PLATFORM_IOS)
        ])
        
        resultData.append(configuration.dataUserId.data(using: .utf8)!.fill(length: 16, repeating: 0x00))
        resultData.append(configuration.hardwareId.data(using: .utf8)!.fill(length: 16, repeating: 0x00))
        resultData.append(configuration.deviceNumber.mergeToData(configuration.dataDirection, configuration.relayNumber)!)
        resultData.append(encryptedResponse)
        
        return resultData
    }
    
    private static func macfit(configuration: BLEScanConfiguration, installationId: String, supportsResultCode: Bool, encryptedResponse: Data) -> Data {
        // The result code type carries the same body as the installationId type,
        // including the length prefix, so it is also used when there is no
        // installationId - the length is then zero. Without a capability byte
        // nothing changes: older firmware keeps receiving 0x07 or 0x06 exactly as
        // before. Sending 0x08 to firmware that does not know it would be parsed
        // as a direction challenge and fail the pass, hence the capability check.
        let challengeHeader: Int
        
        if supportsResultCode {
            challengeHeader = PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE_WITH_RESULTCODE
        } else if !installationId.isEmpty {
            challengeHeader = PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE_WITH_INSTALLATIONID
        } else {
            challengeHeader = PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE
        }
        
        var resultData = Data([
            UInt8(PacketHeaders.PROTOCOLV2.GROUP.AUTH),
            UInt8(challengeHeader),
            UInt8(PacketHeaders.PLATFORM_IOS)
        ])
        
        resultData.append(configuration.dataUserId.data(using: .utf8)!.fill(length: 16, repeating: 0x00))
        resultData.append(configuration.dataUserBarcode.data(using: .utf8)!.fill(length: 16, repeating: 0x00))
        resultData.append(configuration.qrCodeId.replacingOccurrences(of: "-", with: "").data(using: .hexadecimal)!)
        resultData.append(configuration.language == Language.EN ? 0x01 : 0x00)
        
        // Body shape follows the opcode, never a separate flag. If these two ever
        // drift apart the device reads the length byte where the encrypted
        // challenge starts and every pass fails. An empty installationId is sent
        // as a zero length, which the device reads as "no installation id"
        if challengeHeader != PacketHeaders.PROTOCOLV2.AUTH.MACFIT_CHALLENGE {
            let installationIdData = Data(installationId.utf8)
            resultData.append(UInt8(installationIdData.count))
            resultData.append(installationIdData)
        }
        
        resultData.append(encryptedResponse)
        
        return resultData
    }
}
