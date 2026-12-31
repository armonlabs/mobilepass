//
//  MacRequest.swift
//  MobilePassSDK
//

import Foundation

/// Values that the SDK adds to the requests and error meanings of the Mac+ API (sections 3.2, 3.3 and 6.3)
enum MacRequest {
    
    private static let codeReplayed = "REPLAYED_REQUEST"
    
    private static let pathBluetooth = "/integrations/armon/ble/access"
    
    /// The part of a pass request that is signed, nil when the id is not a UUID. The value is
    /// written as it came from the server.
    static func accessBody(qrCodeId: String) -> String? {
        return CredentialValidator.isUUID(qrCodeId) ? "{\"qrCodeId\":\"\(qrCodeId)\"}" : nil
    }
    
    /// Request of a Bluetooth pass as Mac+ receives it from the device, nil when the id is not a UUID
    static func bluetoothAccess(qrCodeId: String) -> MobilePassRequest? {
        return accessBody(qrCodeId: qrCodeId).map {
            MobilePassRequest(method: "POST", path: pathBluetooth, query: nil, body: $0)
        }
    }
    
    /// Body that the device sends to Mac+. Fields of the app are kept, except for the QR code id.
    static func bluetoothBody(appFields: [String: String], qrCodeId: String, sdkVersion: String, appVersion: String?, installationId: String?) -> [String: String] {
        var body = ["sdkVersion": sdkVersion, "os": "iOS"]
        
        if let appVersion = appVersion, !appVersion.isEmpty {
            body["appVersion"] = appVersion
        }
        
        if let installationId = installationId, !installationId.isEmpty {
            body["installationId"] = installationId
        }
        
        body.merge(appFields) { _, app in app }
        body["qrCodeId"] = qrCodeId
        
        return body
    }
    
    /// Headers that the SDK knows itself
    static func sdkHeaders(sdkVersion: String, appVersion: String?, installationId: String?, language: String) -> [String: String] {
        var headers = [
            "x-armon-sdk-version":  sdkVersion,
            "x-os":                 "iOS",
            "accept-language":      language
        ]
        
        if let appVersion = appVersion, !appVersion.isEmpty {
            headers["x-app-version"] = appVersion
        }
        
        if let installationId = installationId, !installationId.isEmpty {
            headers["x-mobkit-deviceid"] = installationId
        }
        
        return headers
    }
    
    /// Headers of the app are never changed since they may be signed, the SDK only adds the missing ones
    static func merge(appHeaders: [String: String], sdkHeaders: [String: String]) -> [String: String] {
        let names = Set(appHeaders.keys.map { $0.lowercased() })
        return appHeaders.merging(sdkHeaders.filter { !names.contains($0.key.lowercased()) }) { app, _ in app }
    }
    
    /// Answer of the server other than success. The body can be empty, e.g. on 401.
    static func rejected(status: Int, body: Data?) -> RequestError {
        // Not every error comes from the application, e.g. a gateway page
        let content = body.flatMap { try? JSONDecoder().decode(ResponseMessage.self, from: $0) }
        let code    = content?.code?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? content?.code : nil
        
        // The network layer may repeat a request on its own when a connection
        // drops, in that case this is the answer to the second copy
        return RequestError(failure: code == codeReplayed
                            ? .resultUnknown(code: code, httpStatus: status)
                            : .serverRejected(code: code, httpStatus: status))
    }
    
    /// No answer. Only the listed causes prove that the request has never left the phone.
    static func withoutAnswer(_ error: Error?) -> RequestError {
        switch (error as? URLError)?.code {
        case .some(.notConnectedToInternet), .some(.cannotFindHost), .some(.cannotConnectToHost), .some(.dnsLookupFailed),
             .some(.dataNotAllowed), .some(.internationalRoamingOff), .some(.secureConnectionFailed),
             .some(.serverCertificateHasBadDate), .some(.serverCertificateUntrusted), .some(.serverCertificateHasUnknownRoot),
             .some(.serverCertificateNotYetValid), .some(.appTransportSecurityRequiresSecureConnection):
            return RequestError(failure: .notSent)
        default:
            return RequestError(failure: .resultUnknown(code: nil, httpStatus: nil))
        }
    }
}
