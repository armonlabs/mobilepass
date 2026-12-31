//
//  ListSeal.swift
//  MobilePassSDK
//

import Foundation

/// HMAC over the stored definition list
enum ListSeal {
    
    static func create(key: Data, qrCodes: String, accessPoints: String) -> String {
        let first = Data(qrCodes.utf8)
        
        // Length keeps the border between the two texts fixed
        return CryptoManager.shared.hmacSHA256(key: key, data: Data("\(first.count)\n".utf8) + first + Data(accessPoints.utf8)).base64EncodedString()
    }
    
    static func isValid(key: Data, qrCodes: String, accessPoints: String, seal: String) -> Bool {
        return create(key: key, qrCodes: qrCodes, accessPoints: accessPoints) == seal
    }
}
