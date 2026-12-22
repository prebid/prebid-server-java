package org.prebid.server.hooks.modules.intentiq.identity.model.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public final class MetricsPushProperties {

    String url;

    String token;

    String instance;

    @JsonProperty("interval-seconds")
    int intervalSeconds = 60;

    @JsonProperty("timeout-ms")
    long timeoutMs = 5_000L;
}
