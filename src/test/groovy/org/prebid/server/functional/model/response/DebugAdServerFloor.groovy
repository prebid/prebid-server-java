package org.prebid.server.functional.model.response

import com.fasterxml.jackson.annotation.JsonProperty
import groovy.transform.ToString
import org.prebid.server.functional.model.Currency

@ToString(includeNames = true, ignoreNulls = true)
class DebugAdServerFloor {

    Float floor
    @JsonProperty("cur")
    Currency currency
    List<AdServerDealDebug> deals
}
