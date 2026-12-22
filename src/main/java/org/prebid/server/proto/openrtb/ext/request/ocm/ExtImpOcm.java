package org.prebid.server.proto.openrtb.ext.request.ocm;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

@Value(staticConstructor = "of")
public class ExtImpOcm {

    @JsonProperty("publisherId")
    String publisherId;

    @JsonProperty("placementId")
    String placementId;

    @JsonProperty("tmaxBufferMs")
    Integer tmaxBufferMs;
}
