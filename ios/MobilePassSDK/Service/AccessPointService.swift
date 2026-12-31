//
//  AccessPointService.swift
//  MobilePassSDK
//

import Foundation

class AccessPointService {
    
    /// Result code arrives in the body for success and in the failure for the rest
    func remoteOpen(qrCodeId: String, completion: @escaping (Result<ResponseMessage?, RequestError>) -> Void) {
        guard let body = MacRequest.accessBody(qrCodeId: qrCodeId) else {
            completion(.failure(RequestError(failure: .notSent)))
            return
        }
        
        BaseService.shared.send(ServiceRequest(method: "POST", path: "/armon/access", body: body, isAccess: true), completion: completion)
    }
}
