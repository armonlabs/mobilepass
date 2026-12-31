//
//  PassFlowResultCode.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 1.06.2023.
//

import Foundation

public enum PassFlowResultCode: Int, Codable {
    case CANCEL     = 1
    case SUCCESS    = 2
    case FAIL       = 3
    case FAIL_PERMISSION = 4
    case FAIL_BLE_DISABLED = 5
    case FAIL_LOCATION_TIMEOUT = 6
    /// The request was sent but no answer was received, the door may have been opened
    case FAIL_RESULT_UNKNOWN = 7
    /// The app did not provide a usable token and signature
    case FAIL_CREDENTIALS_UNAVAILABLE = 8
}
