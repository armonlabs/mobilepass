//
//  DataService.swift
//  MobilePassSDK
//

import Foundation

class DataService {
    func sendUserInfo(request: RequestSetUserData, completion: @escaping (Result<ResponseDefault?, RequestError>) -> Void) {
        BaseService.shared.send(ServiceRequest(method: "POST", path: "/armon/setpublickey", body: BaseService.toJson(request.dictionary)),
                                ignoreContent: true, completion: completion)
    }
    
    func getAccessList(pagination: RequestPagination, syncDate: Int64?, completion: @escaping (Result<ResponseAccessPointList?, RequestError>) -> Void) {
        var query = "t=\(pagination.t ?? 100)&s=\(pagination.s ?? 0)"
        
        if let syncDate = syncDate {
            query += "&d=\(syncDate)"
        }
        
        BaseService.shared.send(ServiceRequest(method: "GET", path: "/armon/listAccessPointsRequest", query: query),
                                completion: completion)
    }
}
