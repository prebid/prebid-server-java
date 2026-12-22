package org.prebid.server.proto.openrtb.ext.response;

import lombok.Value;
import org.prebid.server.proto.openrtb.ext.request.AdServerMode;

import java.util.Map;

/**
 * Defines the contract for bidresponse.ext.prebid.as
 */
@Value(staticConstructor = "of")
public class ExtBidResponsePrebidAdServer {

    AdServerMode mode;

    Boolean shortCircuited;

    Map<String, ExtBidResponsePrebidAdServerDerivedFloor> derivedFloors;
}
