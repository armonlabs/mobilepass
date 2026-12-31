//
//  CredentialValidator.swift
//  MobilePassSDK
//

import Foundation

/// Check of the values that the app provides. Their meaning is between the app
/// and Mac+, except for the request id: the device reports the result of a pass
/// with it and it must never be used twice.
class CredentialValidator {
    
    static let requestIdHeader  = "X-Request-Id"
    static let requestIdField   = "requestId"
    
    private static let uuid     = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"
    private static let name     = "[A-Za-z0-9!#$%&'*+.^_`|~-]+"
    /// Printable, cannot start or end with a space
    private static let value    = "[\\x21-\\x7E]([\\x20-\\x7E]*[\\x21-\\x7E])?"
    
    private static let rememberedRequestCount = 500
    
    private var usedRequestIds: [String] = []
    
    static func isUUID(_ value: String?) -> Bool {
        return matches(uuid, value)
    }
    
    /// Request id among the headers of a request, it is not a secret and matches the logs of the SDK, the device and Mac+
    static func requestId(of headers: [String: String]) -> String? {
        return headers.first { $0.key.lowercased() == requestIdHeader.lowercased() }?.value
    }
    
    /// Nil when the values can be used, otherwise the reason without any of the values
    func check(_ values: [String: String], requestIdName: String) -> String? {
        guard values.allSatisfy({ CredentialValidator.matches(CredentialValidator.name, $0.key) }),
              Set(values.keys.map { $0.lowercased() }).count == values.count else {
            return "a name is invalid or repeated"
        }
        
        if let invalid = values.first(where: { !CredentialValidator.matches(CredentialValidator.value, $0.value) }) {
            return "\(invalid.key) is empty or has invalid characters"
        }
        
        // Only the names of headers are case insensitive
        let isHeader    = requestIdName == CredentialValidator.requestIdHeader
        let found       = values.first { $0.key == requestIdName || (isHeader && $0.key.lowercased() == requestIdName.lowercased()) }
        
        guard let requestId = found?.value.lowercased(), CredentialValidator.isUUID(requestId) else {
            return "\(requestIdName) is missing or not a UUID"
        }
        
        if usedRequestIds.contains(requestId) {
            return "\(requestIdName) has been used before"
        }
        
        usedRequestIds.append(requestId)
        
        if usedRequestIds.count > CredentialValidator.rememberedRequestCount {
            usedRequestIds.removeFirst()
        }
        
        return nil
    }
    
    private static func matches(_ pattern: String, _ value: String?) -> Bool {
        return value?.range(of: "\\A\(pattern)\\z", options: .regularExpression) != nil
    }
}
