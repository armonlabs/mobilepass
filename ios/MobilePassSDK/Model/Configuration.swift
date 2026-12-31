//
//  Configuration.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 17.02.2021.
//

import Foundation

public class Configuration {
    /**
     Provides the member token and signature of each request.
     
     The SDK keeps a strong reference, prefer an object that does not hold a view controller.
     */
    var credentialProvider: MobilePassCredentialProvider
    
    /** Member id that will be used for validation to pass */
    var memberId: String
    
    /** Barcode id that received with Benefits System */
    var barcode: String?

    /** Application installation id for identifying unique installation */
    var installationId: String?
    
    /** Root address of the Mac+ API, e.g. https://api.macfit.com */
    var serverUrl: String
    
    /** Language code to localize texts [tr | en] */
    var language: String?
        
    /** Bluetooth connection timeout in seconds, default 10 seconds */
    var connectionTimeout: Int?
    
    /** Location verification timeout in seconds (for remote access with location requirement), default 30 seconds */
    var locationVerificationTimeout: Int?
        
    /**
        Flag to decide action when BLE is unavailable (disabled, missing permissions, etc.)
        "true" means continue to next action (e.g., remote access) if BLE requirements not met
        "false" means wait for user to satisfy BLE requirements
    
        @default false
     */
    var continueWithoutBLE: Bool?
    
    /** Minimum level to be informed about logs, default LogLevel.INFO (2) */
    var logLevel: LogLevel?
    
    /** Optional listener instance for MobilePass SDK callbacks */
    var delegate: MobilePassDelegate?
    
    
    public init(memberId: String,
                serverUrl: String,
                credentialProvider: MobilePassCredentialProvider,
                barcode: String?,
                installationId: String?,
                language: String?,
                connectionTimeout: Int?,
                locationVerificationTimeout: Int?,
                continueWithoutBLE: Bool?,
                logLevel: LogLevel? = nil,
                delegate: MobilePassDelegate? = nil) {
        self.credentialProvider             = credentialProvider
        self.memberId                       = memberId
        self.barcode                        = barcode
        self.installationId                 = installationId
        self.serverUrl                      = serverUrl
        self.language                       = language
        self.connectionTimeout              = connectionTimeout
        self.locationVerificationTimeout    = locationVerificationTimeout
        self.continueWithoutBLE             = continueWithoutBLE
        self.logLevel                       = logLevel
        self.delegate                       = delegate
    }
    
    public func getLog() -> String {
        // Member details are not written to the logs
        return "ServerUrl: \(serverUrl)"
            + " | MemberId: \(memberId.isEmpty ? "Empty" : "Set")"
            + " | Barcode: \(barcode?.isEmpty == false ? "Set" : "Empty")"
            + " | InstallationId: \(installationId?.isEmpty == false ? "Set" : "Empty")"
            + " | ContinueWithoutBLE: \(continueWithoutBLE ?? ConfigurationDefaults.ContinueWithoutBLE)"
            + " | BLEConnectionTimeout: \(connectionTimeout ?? ConfigurationDefaults.BLEConnectionTimeout)"
    }
    
}
