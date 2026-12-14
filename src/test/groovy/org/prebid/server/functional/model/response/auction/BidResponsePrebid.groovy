package org.prebid.server.functional.model.response.auction

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.databind.annotation.JsonNaming
import groovy.transform.ToString

@ToString(includeNames = true, ignoreNulls = true)
@JsonNaming(PropertyNamingStrategies.LowerCaseStrategy)
class BidResponsePrebid {

    Long auctionTimeStamp
    Map passThrough
    ExtModule modules
    AnalyticsPrebid analytics
    @JsonProperty("as")
    ResponsePrebidAdServer adServer
}
