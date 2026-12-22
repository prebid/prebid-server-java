package org.prebid.server.hooks.modules.intentiq.identity.model.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class CacheProperties {

    private boolean enabled;

    private String provider = "redis";

    private int ttlseconds = 43_200;

    @JsonProperty("max-keys")
    private int maxKeys = 10;

    @JsonProperty("ttl-ceiling-first-party-seconds")
    private int ttlCeilingFirstPartySeconds = 86_400;

    @JsonProperty("ttl-ceiling-third-party-seconds")
    private int ttlCeilingThirdPartySeconds = 43_200;

    @JsonProperty("ttl-ceiling-device-seconds")
    private int ttlCeilingDeviceSeconds = 3_600;

    @JsonProperty("negative-ttl-seconds")
    private int negativeTtlSeconds = 120;

    @JsonProperty("in-progress-ttl-seconds")
    private int inProgressTtlSeconds = 30;

    @JsonProperty("l2-timeout-ms")
    private long l2TimeoutMs = 30;
}
