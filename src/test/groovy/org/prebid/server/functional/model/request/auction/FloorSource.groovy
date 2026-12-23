package org.prebid.server.functional.model.request.auction

import com.fasterxml.jackson.annotation.JsonValue
import groovy.transform.ToString

@ToString(includeNames = true, ignoreNulls = true)
enum FloorSource {

    CPM, PRIORITY_ADJUSTED_CPM, INVALID

    @JsonValue
    String getValue() {
        name().toLowerCase()
    }
}
