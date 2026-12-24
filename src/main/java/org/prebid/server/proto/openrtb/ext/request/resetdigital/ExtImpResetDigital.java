package org.prebid.server.proto.openrtb.ext.request.resetdigital;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

@Value(staticConstructor = "of")
public class ExtImpResetDigital {

    @JsonProperty("pubId")
    String pubId;

    String placementId;
}
