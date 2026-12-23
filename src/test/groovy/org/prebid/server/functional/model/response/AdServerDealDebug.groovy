package org.prebid.server.functional.model.response

import groovy.transform.ToString
import org.prebid.server.functional.model.bidder.BidderName

@ToString(includeNames = true, ignoreNulls = true)
class AdServerDealDebug {

    BidderName bidder
    String dealId
    Float value
}
