package org.prebid.server.hooks.modules.intentiq.identity.model.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public final class RedisProperties {

    String host;

    Integer port;

    String username;

    String password;

    boolean ssl;

    @JsonProperty("verify-hostname")
    boolean verifyHostname = true;

    @JsonProperty("ca-cert-path")
    String caCertPath;

    boolean cluster;

    @JsonProperty("max-pool-size")
    int maxPoolSize = 32;

    @JsonProperty("max-pool-waiting")
    int maxPoolWaiting = 1024;
}
