package org.prebid.server.proto.openrtb.ext.response;

import lombok.Builder;
import lombok.Value;

import java.util.List;
import java.util.Map;

/**
 * Defines the contract for bidresponse.ext.debug.as
 */
@Builder(toBuilder = true)
@Value
public class ExtDebugAdServer {

    List<ExtDebugAdServerStrippedDeal> stripped;

    List<String> skipped;

    ExtDebugAdServerPhases phases;

    Map<String, ExtDebugAdServerFloor> floors;
}
