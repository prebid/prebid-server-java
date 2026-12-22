package org.prebid.server.proto.openrtb.ext.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Value;

import java.util.List;
import java.util.Map;

/**
 * Defines the contract for bidrequest.ext.prebid.as
 */
@Builder(toBuilder = true)
@Value
public class ExtRequestPrebidAdServer {

    @JsonProperty("ap")
    Boolean allowPriority;

    @JsonProperty("apb")
    List<String> allowPriorityBidders;

    AdServerMode mode;

    Long tmaxMs;

    ExtRequestPrebidAdServerFloor floor;

    ExtRequestPrebidAdServerShortCircuit shortCircuit;

    Map<String, Integer> priorityOffsets;
}
