package org.prebid.server.proto.openrtb.ext.request;

import lombok.Value;

/**
 * Defines the contract for bidrequest.ext.prebid.as.floor
 */
@Value(staticConstructor = "of")
public class ExtRequestPrebidAdServerFloor {

    Boolean enabled;

    AdServerFloorSource source;
}
