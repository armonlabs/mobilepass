//
//  PacketHeaders.swift
//  MobilePassSDK
//
//  Created by Erinc Cakir on 9.02.2021.
//

import Foundation

struct PacketHeaders {
    
    static let PLATFORM_IOS = 0xF1
    
    enum PROTOCOLV2 {
        enum COMMON {
            static let FAILURE = 0x20
            static let SUCCESS = 0x21
        }
        enum GROUP {
            static let AUTH = 0x01
        }
        enum AUTH {
            static let PUBLICKEY_CHALLENGE                  = 0x01
            static let CHALLENGE_RESULT                     = 0x03
            static let DIRECTION_CHALLENGE                  = 0x05
            static let MACFIT_CHALLENGE                     = 0x06
            static let MACFIT_CHALLENGE_WITH_INSTALLATIONID = 0x07
            /**
             * Same body as MACFIT_CHALLENGE_WITH_INSTALLATIONID, sent only to
             * declare that this client understands the extended result.
             *
             * Must never be sent speculatively: firmware that does not know this
             * type parses the request as a direction challenge, reads every
             * field from the wrong offset and fails the pass.
             */
            static let MACFIT_CHALLENGE_WITH_RESULTCODE     = 0x08
            /// Extended challenge result, answered only to MACFIT_CHALLENGE_WITH_RESULTCODE
            static let CHALLENGE_RESULT_WITH_CODE           = 0x09
            /// First message of the Mac+ flow, sent only when the device declares MAC_PLUS
            static let MAC_PLUS_START                       = 0x0A
            static let MAC_PLUS_CHUNK                       = 0x0B
            /// Result of the Mac+ flow
            static let MAC_PLUS_RESULT                      = 0x0C
        }
        /**
         * Capability bits appended to the public key challenge by newer firmware.
         *
         * The byte may be absent altogether. Unknown bits are ignored rather than
         * treated as an invalid packet, so that further capabilities can be added
         * without an SDK update.
         */
        enum CAPABILITY {
            static let RESULT_CODE = 0x01
            static let MAC_PLUS    = 0x02
        }
        enum FAILURE_REASON {
            static let NOACCESSRIGHT                = 0x01
            static let UNKNOWN_CREDENTIAL_OWNER     = 0x02
            static let INVALID_CONFIGURATION        = 0x03
            static let UNHANDLED_FAILURE            = 0x04
            static let ANTIPASSBACK_REJECT          = 0x05
            static let ANTIPASSBACK_TIMEOUT         = 0x06
            static let CREDENTIAL_EXPIRED           = 0x08
            static let INSUFFICIENT_FUND            = 0x09
            static let RULE_REJECT                  = 0x0A
            static let STATE_OPENED                 = 0x0C
            static let STATE_DISABLED               = 0x0D
            static let MULTIFACTOR_REQUIRED         = 0x0E
            static let USER_FORBIDDEN               = 0x0F
            static let USER_DISABLED                = 0x10
            static let RELAY_NOT_AVAILABLE          = 0x11
            static let CHALLENGE_FAIL               = 0x12
            static let INVALID_CHALLENGE            = 0x13
            static let MIFARE_FINGERPRINT_NOT_MATCH = 0x14
            static let MIFARE_FINGERPRINT_TIMEOUT   = 0x15
            static let REGION_CAPACITY_FULL         = 0x16
        }
    }
}
