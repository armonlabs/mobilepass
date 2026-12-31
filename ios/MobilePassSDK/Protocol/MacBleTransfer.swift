//
//  MacBleTransfer.swift
//  MobilePassSDK
//

import Foundation

/// Progress of a single Mac+ message on a single connection
class MacBleTransfer {
    
    let challenge: Data
    
    private var frames: [Data] = []
    private var nextFrame = 0
    
    init(challenge: Data) {
        self.challenge = challenge
    }
    
    func start(frames: [Data]) {
        self.frames = frames
    }
    
    /// Next frame to write, nil when everything has been handed over
    func next() -> Data? {
        guard nextFrame < frames.count else {
            return nil
        }
        
        nextFrame += 1
        return frames[nextFrame - 1]
    }
    
    /// From this point on the device may process the message, even if we never hear back
    var isHandedOver: Bool {
        return !frames.isEmpty && nextFrame == frames.count
    }
    
    /// What a disconnection, write error or timeout means at this moment
    var interruption: AttemptFailure {
        return isHandedOver ? .resultUnknown(code: nil, httpStatus: nil) : .notSent
    }
}
