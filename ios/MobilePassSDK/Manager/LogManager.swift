//
//  LogManager.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 17.02.2021.
//

import Foundation
import os

class LogManager: NSObject {
    
    // MARK: Singleton
    
    static let shared = LogManager()
    private override init() {
        super.init()
    }
    
    
    // MARK: Constants
    
    private let LOG_TAG: String = "MobilePass";
    
    /// Reaches the device log of release builds too, unlike print
    private let systemLog = OSLog(subsystem: "com.armongate.mobilepass", category: "MobilePass")
    
    
    // MARK: Public Functions
    
    func info(message: String) -> Void {
        log(level: .Info, message: message, code: nil)
    }
    
    func warn(message: String, code: LogCodes? = nil) -> Void {
        log(level: .Warn, message: message, code: code)
    }
    
    func error(message: String, code: LogCodes? = nil) -> Void {
        log(level: .Error, message: message, code: code)
    }
    
    func debug(message: String) -> Void {
        log(level: .Debug, message: message, code: nil)
    }
    
    func getVersion() -> String {
        return "3.0.0-rc.1"
    }
    
    /// "start" is a value of ProcessInfo.systemUptime
    static func milliseconds(since start: TimeInterval) -> Int {
        return Int((ProcessInfo.processInfo.systemUptime - start) * 1000)
    }
    
    // MARK: Private Functions
    
    private func log(level: LogLevel, message: String, code: LogCodes?) -> Void {
        var prefix = ""
        
        switch level {
        case .Info:
            prefix = "INFO"
            break
        case .Warn:
            prefix = "WARN"
            break
        case .Error:
            prefix = "ERROR"
            break
        case .Debug:
            prefix = "DEBUG"
            break
        }
        
        // Apply log level filtering to both console and delegate
        if (level.rawValue >= ConfigurationManager.shared.getLogLevel()) {
            // Public is safe, secrets and member details are never part of a message
            os_log("%{public}@", log: systemLog, type: systemType(of: level),
                   "\(LOG_TAG) | \(prefix) | \(message)\(code.map { " (\($0.rawValue))" } ?? "")")
            DelegateManager.shared.onLogItemCreated(log: LogItem(level: level.rawValue, code: code?.rawValue, message: message))
        }
    }
    
    /// The info type of the system is not kept on the device, so info messages use the default one
    private func systemType(of level: LogLevel) -> OSLogType {
        switch level {
        case .Debug:
            return .debug
        case .Error:
            return .error
        default:
            return .default
        }
    }
}
