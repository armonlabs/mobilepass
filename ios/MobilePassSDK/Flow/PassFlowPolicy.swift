//
//  PassFlowPolicy.swift
//  MobilePassSDK
//

import Foundation

/// Single place that decides what happens after a failed attempt
enum PassFlowPolicy {
    
    private static let codeRequestNotAccepted  = "A-4001"
    /// The device could not connect to Mac+, its request was not sent
    private static let codeMacNotConnected     = "A-5006"
    private static let httpBadRequest          = 400
    
    /// The other method is tried only when the first attempt certainly had no
    /// effect. Otherwise the member could be charged for a second visit or a
    /// rejection could be bypassed. Unknown codes are not retried.
    static func canTryOtherMethod(after failure: AttemptFailure) -> Bool {
        switch failure {
        case .notSent, .credentialsUnavailable:
            return true
        case .deviceRejected(let code, let httpStatus):
            // Message or token was not accepted, the next attempt carries new ones
            return code == codeRequestNotAccepted || code == codeMacNotConnected || httpStatus == httpBadRequest
        case .legacyDeviceRejected(let code, let reason):
            return !isLegacyRejection(code: code, reason: reason)
        case .serverRejected, .resultUnknown:
            return false
        }
    }
    
    static func resultCode(for failure: AttemptFailure) -> PassFlowResultCode {
        switch failure {
        case .resultUnknown:
            return .FAIL_RESULT_UNKNOWN
        case .credentialsUnavailable:
            return .FAIL_CREDENTIALS_UNAVAILABLE
        default:
            return .FAIL
        }
    }
    
    /// Membership or third party rejection of a previous generation device
    private static func isLegacyRejection(code: String?, reason: Int?) -> Bool {
        if let code = code {
            return code.hasPrefix("A-2") || code.hasPrefix("B-") || code.hasPrefix("C-")
        }
        
        switch reason.flatMap({ BLEFailCode(rawValue: $0) }) {
        case .PerfectGymNoAccess, .BenefitsInvalidCard, .BenefitsLimitReached, .BenefitsNotAllowedClub,
             .BenefitsInvalidInstallationId, .BenefitsBlockedCard:
            return true
        default:
            return false
        }
    }
}
