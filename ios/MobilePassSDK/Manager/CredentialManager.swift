//
//  CredentialManager.swift
//  MobilePassSDK
//

import Foundation

/// Asks the app for the credentials of a single request. They are used once, never
/// stored and never logged.
class CredentialManager {
    
    // MARK: Singleton
    
    static let shared = CredentialManager()
    private init() { }
    
    private static let timeout: TimeInterval = 10
    
    private let validator = CredentialValidator()
    
    // MARK: Public Functions
    
    // Completions are called once, on the main thread. Nil when the app did not provide usable credentials.
    
    /// Headers of a request that the phone sends
    func headers(for request: MobilePassRequest, completion: @escaping ([String: String]?) -> Void) {
        DispatchQueue.main.async {
            self.ask(request, isBluetooth: false, completion: completion)
        }
    }
    
    /// Body fields of a request that the device sends
    func bluetoothFields(for request: MobilePassRequest, completion: @escaping ([String: String]?) -> Void) {
        DispatchQueue.main.async {
            self.ask(request, isBluetooth: true, completion: completion)
        }
    }
    
    // MARK: Private Functions
    
    private func ask(_ request: MobilePassRequest, isBluetooth: Bool, completion: @escaping ([String: String]?) -> Void) {
        guard let provider = ConfigurationManager.shared.getCredentialProvider() else {
            LogManager.shared.error(message: "Credential provider is not set, request cannot be sent")
            completion(nil)
            return
        }
        
        var answered = false
        let askedAt = ProcessInfo.processInfo.systemUptime
        
        let timeout = DispatchWorkItem {
            guard !answered else { return }
            
            answered = true
            LogManager.shared.warn(message: "App did not provide credentials in time for \(request.path)")
            completion(nil)
        }
        
        DispatchQueue.main.asyncAfter(deadline: .now() + CredentialManager.timeout, execute: timeout)
        
        let requestIdName = isBluetooth ? CredentialValidator.requestIdField : CredentialValidator.requestIdHeader
        
        let onAnswer: (Result<[String: String], Error>) -> Void = { result in
            DispatchQueue.main.async {
                guard !answered else { return }
                
                answered = true
                timeout.cancel()
                
                let values = try? result.get()
                // Details of the app's error are not logged, they may contain the token
                let problem = values.map { self.validator.check($0, requestIdName: requestIdName) } ?? "app reported an error"
                
                if let problem = problem {
                    LogManager.shared.warn(message: "Credentials are not available for \(request.path): \(problem)")
                } else {
                    LogManager.shared.info(message: "App provided credentials for \(request.path) in \(LogManager.milliseconds(since: askedAt))ms")
                }
                
                completion(problem == nil ? values : nil)
            }
        }
        
        if isBluetooth {
            provider.bluetoothFields(for: request, completion: onAnswer)
        } else {
            provider.headers(for: request, completion: onAnswer)
        }
    }
}

/// Credentials of a Bluetooth attempt, asked while scanning so that the member
/// does not wait for them after the device is found. Used on the main thread only.
class PendingCredentials {
    
    private var completed = false
    private var fields: [String: String]?
    private var listener: (([String: String]?) -> Void)?
    
    init(request: MobilePassRequest) {
        CredentialManager.shared.bluetoothFields(for: request) { result in
            self.completed  = true
            self.fields     = result
            self.deliver()
        }
    }
    
    func whenReady(_ listener: @escaping ([String: String]?) -> Void) {
        self.listener = listener
        deliver()
    }
    
    private func deliver() {
        guard completed, let listener = listener else { return }
        
        let result = fields
        
        // A signature is valid for a single message
        self.listener   = nil
        self.fields     = nil
        
        listener(result)
    }
}
