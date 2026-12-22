package org.prebid.server.hooks.modules.intentiq.identity.model.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public final class AerospikeProperties {

    String host;

    Integer port = 3000;

    String namespace;

    String set;

    String user;

    String password;

    @JsonProperty("connect-timeout-ms")
    int connectTimeoutMs = 1_000;

    @JsonProperty("timeout-ms")
    int timeoutMs = 100;

    @JsonProperty("max-connections-per-node")
    int maxConnectionsPerNode = 100;
}
