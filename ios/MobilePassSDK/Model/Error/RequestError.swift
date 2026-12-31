//
//  RequestError.swift
//  MobilePassSDK
//

import Foundation

struct RequestError: Error {
    let failure: AttemptFailure
    
    /// 0 when there is no answer from the server
    var status: Int {
        return failure.httpStatus ?? 0
    }
}
