package org.prebid.server.proto.openrtb.ext.response;

import lombok.Value;

/**
 * Defines the contract for bidresponse.ext.debug.as.phases
 */
@Value(staticConstructor = "of")
public class ExtDebugAdServerPhases {

    Long adserverMs;

    Long biddersMs;
}
