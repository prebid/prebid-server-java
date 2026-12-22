package org.prebid.server.proto.openrtb.ext.request;

import lombok.Value;

/**
 * Defines the contract for bidrequest.ext.prebid.as.short_circuit
 */
@Value(staticConstructor = "of")
public class ExtRequestPrebidAdServerShortCircuit {

    Boolean enabled;

    Integer maxPriority;
}
