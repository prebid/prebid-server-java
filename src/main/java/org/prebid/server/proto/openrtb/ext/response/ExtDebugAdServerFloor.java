package org.prebid.server.proto.openrtb.ext.response;

import lombok.Value;

import java.math.BigDecimal;
import java.util.List;

/**
 * Defines the contract for bidresponse.ext.debug.as.floors.{impid}
 */
@Value(staticConstructor = "of")
public class ExtDebugAdServerFloor {

    BigDecimal floor;

    String cur;

    List<ExtDebugAdServerFloorDeal> deals;
}
