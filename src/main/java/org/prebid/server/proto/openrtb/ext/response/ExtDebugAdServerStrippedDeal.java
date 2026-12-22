package org.prebid.server.proto.openrtb.ext.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

/**
 * Defines the contract for bidresponse.ext.debug.as.stripped[i]
 */
@Value(staticConstructor = "of")
public class ExtDebugAdServerStrippedDeal {

    String seat;

    @JsonProperty("impid")
    String impId;

    @JsonProperty("bidid")
    String bidId;

    String reason;
}
