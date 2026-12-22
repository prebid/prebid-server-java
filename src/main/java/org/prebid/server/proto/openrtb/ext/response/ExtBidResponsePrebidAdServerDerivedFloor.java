package org.prebid.server.proto.openrtb.ext.response;

import lombok.Value;

import java.math.BigDecimal;

/**
 * Defines the contract for bidresponse.ext.prebid.as.derived_floors.{impid}
 */
@Value(staticConstructor = "of")
public class ExtBidResponsePrebidAdServerDerivedFloor {

    BigDecimal floor;

    String cur;

    String bidder;
}
