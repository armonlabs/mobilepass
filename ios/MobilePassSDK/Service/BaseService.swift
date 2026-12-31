//
//  BaseService.swift
//  MobilePassSDK
//

import Foundation
import UIKit

struct ServiceRequest {
    let method: String
    /// Path without the server address and the query
    let path: String
    var query: String? = nil
    var body: String? = nil
    /// Remote pass, waits longer and only 200 is a success
    var isAccess = false
}

/// Sends requests to Mac+. The app gives the headers of every request, nothing is retried automatically.
class BaseService: NSObject {
    
    // MARK: Singleton
    
    static let shared = BaseService()
    private override init() {
        super.init()
    }
    
    // MARK: Constants
    
    private let timeout: TimeInterval = 30
    /// Mac+ may need up to 55 seconds for the decision
    private let timeoutAccess: TimeInterval = 60
    
    // MARK: Private Fields
    
    /// Nothing is written to the disk
    private(set) lazy var session: URLSession = createSession(configuration: .ephemeral)
    
    private lazy var cachedUserAgent: String = {
        let osVersion = ProcessInfo.processInfo.operatingSystemVersionString.replacingOccurrences(of: "Version ", with: "")
        let details = "iOS \(osVersion); \(UIDevice.current.model); \(Locale.current.identifier)"
        
        return "MobilePassSDK/\(LogManager.shared.getVersion()) (\(details.components(separatedBy: .controlCharacters).joined()))"
    }()
    
    // MARK: Public Functions
    
    #if DEBUG
    /// Tests answer the requests without a server
    func useSession(configuration: URLSessionConfiguration) {
        session = createSession(configuration: configuration)
    }
    #endif
    
    /// Completion is called on the main thread
    func send<T: Decodable>(_ request: ServiceRequest, ignoreContent: Bool = false, completion: @escaping (Result<T?, RequestError>) -> Void) {
        let signedRequest = MobilePassRequest(method: request.method, path: request.path, query: request.query, body: request.body ?? "")
        
        CredentialManager.shared.headers(for: signedRequest) { headers in
            guard let headers = headers else {
                completion(.failure(RequestError(failure: .credentialsUnavailable)))
                return
            }
            
            guard let urlRequest = self.createRequest(request, appHeaders: headers) else {
                LogManager.shared.error(message: "Request to \(request.path) could not be created, check the server address")
                completion(.failure(RequestError(failure: .notSent)))
                return
            }
            
            let requestId = CredentialValidator.requestId(of: headers) ?? "None"
            let startedAt = ProcessInfo.processInfo.systemUptime
            LogManager.shared.info(message: "New \(request.method) request to \(request.path), request: \(requestId)")
            
            self.session.dataTask(with: urlRequest) { data, response, error in
                let result: Result<T?, RequestError> = self.readAnswer(request, ignoreContent: ignoreContent, data: data, response: response, error: error)
                
                let status  = (response as? HTTPURLResponse).map { "\($0.statusCode)" } ?? "None"
                let details = "status: \(status), duration: \(LogManager.milliseconds(since: startedAt))ms, request: \(requestId)"
                // Only the type, a description may contain parts of the request
                let cause   = (error as NSError?).map { ", cause: \($0.domain) \($0.code)" } ?? ""
                
                DispatchQueue.main.async {
                    if case .failure(let error) = result {
                        LogManager.shared.warn(message: "Request to \(request.path) failed: \(error.failure), \(details)\(cause)")
                    } else {
                        LogManager.shared.info(message: "Request to \(request.path) completed, \(details)")
                    }
                    
                    completion(result)
                }
            }.resume()
        }
    }
    
    static func toJson(_ data: [String: Any]) -> String {
        guard let json = try? JSONSerialization.data(withJSONObject: data, options: [.withoutEscapingSlashes]) else {
            return "{}"
        }
        
        return String(decoding: json, as: UTF8.self)
    }
    
    // MARK: Private Functions
    
    private func createSession(configuration: URLSessionConfiguration) -> URLSession {
        return URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    }
    
    private func createRequest(_ serviceRequest: ServiceRequest, appHeaders: [String: String]) -> URLRequest? {
        let configuration   = ConfigurationManager.shared
        let address         = configuration.getServerURL() + serviceRequest.path + (serviceRequest.query.map { "?\($0)" } ?? "")
        
        guard let url = URL(string: address), url.host != nil else {
            return nil
        }
        
        var headers = MacRequest.sdkHeaders(sdkVersion: LogManager.shared.getVersion(),
                                            appVersion: configuration.getAppVersion(),
                                            installationId: serviceRequest.isAccess ? configuration.getInstallationId() : nil,
                                            language: configuration.getLanguage())
        headers["Accept"]           = "application/json"
        headers["Cache-Control"]    = "no-cache"
        headers["User-Agent"]       = cachedUserAgent
        
        if serviceRequest.body != nil {
            headers["Content-Type"] = "application/json"
        }
        
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: serviceRequest.isAccess ? timeoutAccess : timeout)
        request.httpMethod          = serviceRequest.method
        request.httpBody            = serviceRequest.body.map { Data($0.utf8) }
        request.allHTTPHeaderFields = MacRequest.merge(appHeaders: appHeaders, sdkHeaders: headers)
        
        return request
    }
    
    private func readAnswer<T: Decodable>(_ request: ServiceRequest, ignoreContent: Bool, data: Data?, response: URLResponse?, error: Error?) -> Result<T?, RequestError> {
        guard error == nil, let status = (response as? HTTPURLResponse)?.statusCode else {
            return .failure(MacRequest.withoutAnswer(error))
        }
        
        // Only 200 confirms that the door has been opened
        let succeeded = request.isAccess ? status == 200 : (200...299).contains(status)
        
        guard succeeded else {
            return .failure(MacRequest.rejected(status: status, body: data))
        }
        
        guard !ignoreContent, let data = data, !data.isEmpty else {
            return .success(nil)
        }
        
        do {
            return .success(try JSONDecoder().decode(T.self, from: data))
        } catch {
            // Succeeded but the content is not readable
            return .failure(RequestError(failure: .resultUnknown(code: nil, httpStatus: status)))
        }
    }
}

extension BaseService: URLSessionTaskDelegate {
    /// Headers of the app are valid only for the address they were given for
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
