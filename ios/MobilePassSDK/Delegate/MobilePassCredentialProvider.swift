//
//  MobilePassCredentialProvider.swift
//  MobilePassSDK
//

import Foundation

/// What the app needs to know about a request to give its credentials. Use the values as they are.
public struct MobilePassRequest {
    public let method:      String
    /// Path without the server address and the query
    public let path:        String
    /// Without the question mark, nil when there is none
    public let query:       String?
    /// Empty when the request has no body
    public let body:        String
}

/// Implemented by the app. The SDK does not hold any credentials, it asks the app for
/// the ones of every request and forwards them as they are.
///
/// The channel decides which function is called. Both are called on the main thread, the
/// answer is expected within 10 seconds and must have new values each time.
/// Their names are in the Mac+ integration document.
/// Only the first answer is taken into account, it can be given from any thread.
public protocol MobilePassCredentialProvider: AnyObject {
    /// The phone sends the request itself. The answer has HTTP headers.
    func headers(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void)
    
    /// Pass over Bluetooth, the device at the door sends the request. The answer has fields of the request body.
    func bluetoothFields(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void)
}
