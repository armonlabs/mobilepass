//
//  PassFlowResult.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 1.06.2023.
//

import Foundation

public struct PassFlowResult {
    public var result:      Int
    public var direction:   Int?
    public var clubId:      String?
    public var clubName:    String?
    public var states:      [PassFlowState]
    /// Only from devices that use the previous Bluetooth flow
    public var message:     String?
    public var code:        String?
    /// Status of the answer of Mac+, nil when there is none
    public var httpStatus:  Int?

    init(result: PassFlowResultCode, states: [PassFlowState], direction: Direction?, clubId: String?, clubName: String?, message: String?, code: String?, httpStatus: Int?) {
        self.result     = result.rawValue
        self.direction  = direction != nil ? direction!.rawValue : nil
        self.clubId     = clubId
        self.clubName   = clubName
        self.states     = states
        self.message    = message
        self.code       = code
        self.httpStatus = httpStatus
    }
}
