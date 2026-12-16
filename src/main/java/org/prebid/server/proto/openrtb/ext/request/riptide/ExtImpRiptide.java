package org.prebid.server.proto.openrtb.ext.request.riptide;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

import java.math.BigDecimal;

@Value(staticConstructor = "of")
public class ExtImpRiptide {

    @JsonProperty("publisherId")
    String publisherId;

    @JsonProperty("placementId")
    String placementId;

    @JsonProperty("bidfloor")
    BigDecimal bidfloor;
}
