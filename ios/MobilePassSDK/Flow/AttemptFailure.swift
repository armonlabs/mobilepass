//
//  AttemptFailure.swift
//  MobilePassSDK
//

import Foundation

/// Why a single pass attempt, over Bluetooth or remote, did not open the door
enum AttemptFailure: Equatable {
    /// The request certainly was not processed: device not found, no connection, message not completed
    case notSent
    /// The app did not provide a usable token and signature, nothing was sent
    case credentialsUnavailable
    /// The request was handed over but there is no answer, the door may have been opened
    case resultUnknown(code: String?, httpStatus: Int?)
    /// Answer of the server
    case serverRejected(code: String?, httpStatus: Int)
    /// Answer of a device that uses the Mac+ flow
    case deviceRejected(code: String?, httpStatus: Int?)
    /// Answer of a device that uses the previous flow
    case legacyDeviceRejected(code: String?, reason: Int?)
    
    var code: String? {
        switch self {
        case .notSent, .credentialsUnavailable:
            return nil
        case .resultUnknown(let code, _), .deviceRejected(let code, _), .legacyDeviceRejected(let code, _):
            return code
        case .serverRejected(let code, _):
            return code
        }
    }
    
    /// Status of the answer of Mac+, nil when there is none
    var httpStatus: Int? {
        switch self {
        case .notSent, .credentialsUnavailable, .legacyDeviceRejected:
            return nil
        case .resultUnknown(_, let httpStatus), .deviceRejected(_, let httpStatus):
            return httpStatus
        case .serverRejected(_, let httpStatus):
            return httpStatus
        }
    }
}
