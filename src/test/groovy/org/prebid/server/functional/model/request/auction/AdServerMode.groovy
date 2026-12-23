package org.prebid.server.functional.model.request.auction

import groovy.transform.ToString

@ToString(includeNames = true, ignoreNulls = true)
enum AdServerMode {

    PARALLEL, PRE_AUCTION, INVALID

    @Override
    String toString() {
        return super.toString()
    }
}
