//
//  DeviceConnectionStatus.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 28.02.2021.
//

import Foundation

public struct DeviceConnectionStatus {
    enum ConnectionState: Int {
        case connecting         = 1
        case connected          = 2
        case failed             = 3
        case disconnected       = 4
        case notFound           = 5
        /// Device uses the Mac+ flow, its own time limits apply from now on
        case macPlusStarted     = 6
    }
    
    var id:             String
    var state:          ConnectionState
    var failReason:     Int?
    /**
     * Displayable text sent by the device.
     *
     * Present on rejections; on success only once the firmware sends one, which
     * is why it is not named after failure. May be truncated when the packet does
     * not fit the negotiated MTU - the result code never is.
     */
    var message:        String?
    /**
     * Result code sent by the device, e.g. A-1001, B-2, C-1234
     *
     * Nil for firmware that does not support result codes, which is expected to
     * be the common case for a while. `failReason` stays the only signal there.
     */
    var resultCode:     String?
    /// Status of the answer of Mac+, only from a device that uses the Mac+ flow
    var httpStatus:     Int? = nil
    /// Set by the Mac+ flow, which knows how far the message has gone
    var macFailure:     AttemptFailure? = nil
    
    /// What a failure means for the rest of the flow
    var failure: AttemptFailure {
        if let macFailure = macFailure {
            return macFailure
        }
        
        // Without an answer from the device nothing has been processed
        return failReason != nil || resultCode != nil ? .legacyDeviceRejected(code: resultCode, reason: failReason) : .notSent
    }
}
