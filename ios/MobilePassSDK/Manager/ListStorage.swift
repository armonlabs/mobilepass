//
//  ListStorage.swift
//  MobilePassSDK
//

import Foundation

/// Stores the definition list together with a seal.
///
/// Public keys of the devices are read only from this list, so a list that was
/// changed on the phone must not be used. It is deleted and downloaded again.
enum ListStorage {
    
    /// QR codes and access points, nil when there is no trustworthy list
    static func load() -> (qrCodes: String, accessPoints: String)? {
        let qrCodes         = value(StorageKeys.LIST_QRCODES)
        let accessPoints    = value(StorageKeys.LIST_ACCESSPOINTS)
        
        if qrCodes.isEmpty && accessPoints.isEmpty {
            return nil
        }
        
        if let key = sealKey(), ListSeal.isValid(key: key, qrCodes: qrCodes, accessPoints: accessPoints, seal: value(StorageKeys.LIST_SEAL)) {
            return (qrCodes, accessPoints)
        }
        
        LogManager.shared.warn(message: "Stored definition list cannot be verified, it will be retrieved again", code: LogCodes.CONFIGURATION_STORAGE)
        
        // Missing version forces a complete synchronization
        for key in [StorageKeys.LIST_QRCODES, StorageKeys.LIST_ACCESSPOINTS, StorageKeys.LIST_SEAL, StorageKeys.LIST_SYNC_DATE, StorageKeys.LIST_VERSION] {
            _ = try? StorageManager.shared.deleteValue(key: key, secure: false)
        }
        
        return nil
    }
    
    static func save(qrCodes: String, accessPoints: String, syncDate: Int64) throws {
        let key: Data
        
        if let storedKey = sealKey() {
            key = storedKey
        } else {
            key = CryptoManager.shared.generateRandomBytes(count: 32)
            // List is still used in this session, but it is not kept without a seal
            _ = try StorageManager.shared.setValue(key: StorageKeys.LIST_SEAL_KEY, value: key.base64EncodedString(), secure: true)
        }
        
        let values = [
            StorageKeys.LIST_QRCODES:       qrCodes,
            StorageKeys.LIST_ACCESSPOINTS:  accessPoints,
            StorageKeys.LIST_SEAL:          ListSeal.create(key: key, qrCodes: qrCodes, accessPoints: accessPoints),
            StorageKeys.LIST_VERSION:       ConfigurationDefaults.CurrentListVersion,
            StorageKeys.LIST_SYNC_DATE:     syncDate.description
        ]
        
        for (key, value) in values {
            _ = try StorageManager.shared.setValue(key: key, value: value, secure: false)
        }
    }
    
    private static func value(_ key: String) -> String {
        return (try? StorageManager.shared.getValue(key: key, secure: false)) ?? ""
    }
    
    private static func sealKey() -> Data? {
        guard let stored = try? StorageManager.shared.getValue(key: StorageKeys.LIST_SEAL_KEY, secure: true), !stored.isEmpty else {
            return nil
        }
        
        return Data(base64Encoded: stored)
    }
}
