package com.armongate.mobilepasssdk.model;

import java.util.List;

public class PassFlowResult {
    public Integer  result;
    public Integer  direction;
    public String   clubId;
    public String   clubName;
    public List<PassFlowState> states;
    /** Only from devices that use the previous Bluetooth flow */
    public String   message;
    public String   code;
    /** Status of the answer of Mac+, null when there is none */
    public Integer  httpStatus;

    public PassFlowResult(Integer result, Integer direction, String clubId, String clubName, List<PassFlowState> states, String message, String code, Integer httpStatus) {
        this.result     = result;
        this.direction  = direction;
        this.clubId     = clubId;
        this.clubName   = clubName;
        this.states     = states;
        this.message    = message;
        this.code       = code;
        this.httpStatus = httpStatus;
    }
}
