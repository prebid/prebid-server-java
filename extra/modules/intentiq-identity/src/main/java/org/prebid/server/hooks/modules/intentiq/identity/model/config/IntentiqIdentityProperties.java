package org.prebid.server.hooks.modules.intentiq.identity.model.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

@Data
@NoArgsConstructor
public final class IntentiqIdentityProperties {

    @JsonProperty("api-endpoint")
    String apiEndpoint;

    @JsonProperty("reports-endpoint")
    String reportsEndpoint;

    @JsonProperty("partner-id")
    String partnerId;

    @JsonProperty("allowed-partner-ids")
    List<String> allowedPartnerIds = Collections.emptyList();

    Long timeout;

    @JsonProperty("reports-timeout")
    Long reportsTimeout;

    CacheProperties cache = new CacheProperties();

    RedisProperties redis;

    AerospikeProperties aerospike;

    @JsonProperty("cache-max-size")
    long cacheMaxSize = 100_000L;

    @JsonProperty("metrics-enabled")
    boolean metricsEnabled = true;

    @JsonProperty("metrics-push")
    MetricsPushProperties metricsPush = new MetricsPushProperties();
}
