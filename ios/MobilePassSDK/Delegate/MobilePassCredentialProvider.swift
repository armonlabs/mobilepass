//
//  MobilePassCredentialProvider.swift
//  MobilePassSDK
//

import Foundation

/// What the app needs to know about a request to sign it. The values are exactly the ones that Mac+ receives.
public struct MobilePassRequest {
    public let method:      String
    /// Path without the server address and the query, e.g. /armon/access
    public let path:        String
    /// Without the question mark, nil when there is none
    public let query:       String?
    /// Text whose hash is signed, empty when the request has no body
    public let body:        String
}

/// Implemented by the app. The SDK does not sign anything, it asks the app for the member
/// token and signature of every request and forwards them as they are.
///
/// The channel decides which function is called. Both are called on the main thread, the
/// answer is expected within 10 seconds and must have a new request id (UUID) each time.
/// Only the first answer is taken into account, it can be given from any thread.
public protocol MobilePassCredentialProvider: AnyObject {
    /// The phone sends the request to Mac+. The answer has HTTP headers: `Authorization`, `X-Request-Id`, `X-Signature`...
    func headers(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void)
    
    /// The device at the door sends the request to Mac+, the phone gives it the content over Bluetooth.
    /// The answer has fields of the body: `memberToken`, `requestId`, `signature`...
    func bluetoothFields(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void)
}
