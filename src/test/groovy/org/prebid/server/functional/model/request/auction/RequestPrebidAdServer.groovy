package org.prebid.server.functional.model.request.auction

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.databind.annotation.JsonNaming
import groovy.transform.ToString
import org.prebid.server.functional.model.bidder.BidderName

import static org.prebid.server.functional.model.bidder.BidderName.GENERIC

@ToString(includeNames = true, ignoreNulls = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy)
class RequestPrebidAdServer {

    @JsonProperty("ap")
    Boolean allowPriority
    @JsonProperty("apb")
    List<BidderName> allowPriorityBidders
    AdServerMode mode
    @JsonProperty("tmax_ms")
    Integer tmax
    AdServerFloor floor
    ShortCircuit shortCircuit
    Map<BidderName, Integer> priorityOffsets

    static RequestPrebidAdServer getDefault(mode = AdServerMode.PRE_AUCTION,
                                            List<BidderName> bidders = [GENERIC]) {
        new RequestPrebidAdServer().tap {
            it.allowPriority = true
            it.allowPriorityBidders = bidders
            it.mode = mode
            it.tmax = 2_500
        }
    }
}
