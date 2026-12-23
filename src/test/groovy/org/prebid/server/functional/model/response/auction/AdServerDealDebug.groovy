package org.prebid.server.functional.model.response.auction

import com.fasterxml.jackson.annotation.JsonValue
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.databind.annotation.JsonNaming
import groovy.transform.ToString
import org.prebid.server.functional.util.PBSUtils

import static org.prebid.server.functional.model.response.auction.AdServerDeal.Type.UNKNOWN

@ToString(includeNames = true, ignoreNulls = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy)
class AdServerDeal {

    Type type
    Float cpm
    Float priorityAdjustedCpm
    Float onSchedule
    Integer priority
    String source

    static getDefault(Type type = UNKNOWN, Integer priority = 1) {
        new AdServerDeal().tap {
            it.onSchedule = PBSUtils.getRandomPrice()
            it.priority = priority
        }
    }

    enum Type {

        INVALID(-1),
        UNKNOWN(0),
        SPONSORSHIP(1),
        RESERVATION(2),
        NON_RESERVATION(3),
        HOUSE(4)

        private final int value

        Type(int value) {
            this.value = value
        }

        @JsonValue
        int getValue() {
            value
        }
    }
}
