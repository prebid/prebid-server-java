package org.prebid.server.proto.openrtb.ext.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

import java.math.BigDecimal;

/**
 * Defines the contract for bidresponse.ext.debug.as.floors.{impid}.deals[i]
 */
@Value(staticConstructor = "of")
public class ExtDebugAdServerFloorDeal {

    String bidder;

    @JsonProperty("dealid")
    String dealId;

    BigDecimal value;
}
