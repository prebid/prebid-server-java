package org.prebid.server.proto.openrtb.ext.request;

import com.fasterxml.jackson.annotation.JsonProperty;

public enum AdServerMode {

    parallel,
    @JsonProperty("pre-auction")
    pre_auction
}
