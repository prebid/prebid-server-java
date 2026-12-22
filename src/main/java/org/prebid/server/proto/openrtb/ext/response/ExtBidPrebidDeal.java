package org.prebid.server.proto.openrtb.ext.response;

import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;

/**
 * Defines the contract for bidresponse.seatbid[i].bid[i].ext.prebid.deal
 */
@Builder(toBuilder = true)
@Value
public class ExtBidPrebidDeal {

    Integer type;

    BigDecimal cpm;

    BigDecimal priorityAdjustedCpm;

    BigDecimal onSchedule;

    Integer priority;

    String source;
}
