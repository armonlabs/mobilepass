//
//  AppVersion.swift
//  MobilePassSDK
//

import Foundation

/// Mac+ expects 5.65.0, build suffixes such as "-uat" are left out
enum AppVersion {
    static func normalize(_ version: String?) -> String? {
        guard let version = version?.trimmingCharacters(in: .whitespacesAndNewlines),
              let range = version.range(of: "\\A[0-9]+(\\.[0-9]+)*", options: .regularExpression) else {
            return nil
        }
        
        return String(version[range])
    }
}
