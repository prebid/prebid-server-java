package org.prebid.server.bidder.optout.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

@Value(staticConstructor = "of")
public class CurrencySettings {

    @JsonProperty("adServerCurrency")
    String adServerCurrency;

    @JsonProperty("granularityMultiplier")
    Integer granularityMultiplier;
}
