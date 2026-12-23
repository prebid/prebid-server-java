package org.prebid.server.functional.model.response

import groovy.transform.ToString
import org.prebid.server.functional.model.bidder.BidderName

@ToString(includeNames = true, ignoreNulls = true)
class DebugAdServer {

    List<StrippedAdServer> stripped
    List<BidderName> skipped
    PhaseAdServer phases
    Map<String, DebugAdServerFloor> floors
}
