package com.armongate.mobilepasssdk.protocol;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.flow.AttemptFailure;

import java.util.ArrayList;
import java.util.List;

/** Progress of a single Mac+ message on a single connection */
public final class MacBleTransfer {

    public final byte[] challenge;

    private List<byte[]>    frames      = new ArrayList<>();
    private int             nextFrame   = 0;
    private boolean         started     = false;

    public MacBleTransfer(byte[] challenge) {
        this.challenge = challenge;
    }

    public void start(List<byte[]> frames) {
        this.frames     = frames;
        this.started    = true;
    }

    /** Next frame to write, null when everything has been handed over */
    public @Nullable byte[] next() {
        return nextFrame < frames.size() ? frames.get(nextFrame++) : null;
    }

    /** From this point on the device may process the message, even if we never hear back */
    public boolean isHandedOver() {
        return started && nextFrame == frames.size();
    }

    /** What a disconnection, write error or timeout means at this moment */
    public AttemptFailure interruption() {
        return isHandedOver() ? AttemptFailure.resultUnknown(null, null) : AttemptFailure.notSent();
    }
}
