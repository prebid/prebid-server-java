package org.prebid.server.hooks.modules.intentiq.identity.config;

import com.aerospike.client.AerospikeClient;
import com.aerospike.client.Host;
import com.aerospike.client.async.EventLoopType;
import com.aerospike.client.async.EventPolicy;
import com.aerospike.client.async.NettyEventLoops;
import com.aerospike.client.policy.ClientPolicy;
import com.codahale.metrics.MetricRegistry;
import io.netty.channel.EventLoopGroup;
import io.vertx.core.Vertx;
import io.vertx.core.internal.VertxInternal;
import io.vertx.core.net.NetClientOptions;
import io.vertx.core.net.PemTrustOptions;
import io.vertx.redis.client.Redis;
import io.vertx.redis.client.RedisAPI;
import io.vertx.redis.client.RedisClientType;
import io.vertx.redis.client.RedisOptions;
import org.apache.commons.collections4.IterableUtils;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdActivityMask;
import org.prebid.server.hooks.modules.intentiq.identity.cache.AerospikeIdentityStore;
import org.prebid.server.hooks.modules.intentiq.identity.cache.CacheTtlPolicy;
import org.prebid.server.hooks.modules.intentiq.identity.cache.IdentityCache;
import org.prebid.server.hooks.modules.intentiq.identity.cache.IdentityStore;
import org.prebid.server.hooks.modules.intentiq.identity.cache.RedisIdentityStore;
import org.prebid.server.hooks.modules.intentiq.identity.cache.RedisStatsReporter;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.metric.MetricsPusher;
import org.prebid.server.hooks.modules.intentiq.identity.metric.NoopIntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.AerospikeProperties;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.CacheProperties;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.IntentiqIdentityProperties;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.MetricsPushProperties;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.RedisProperties;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityAuctionResponseHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityEntrypointHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityModule;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityProcessedAuctionRequestHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityRawAuctionRequestHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ActivityControls;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ConfigResolver;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.FirstPartyKeyExtractor;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.json.JsonMerger;
import org.prebid.server.json.ObjectMapperProvider;
import org.prebid.server.vertx.httpclient.HttpClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@ConditionalOnProperty(prefix = "hooks." + IntentiqIdentityModule.CODE, name = "enabled", havingValue = "true")
@Configuration
public class IntentiqIdentityConfig {

    private static final String MODULE_PREFIX = "hooks.modules." + IntentiqIdentityModule.CODE;
    private static final String CACHE_PREFIX = MODULE_PREFIX + ".cache";
    private static final String METRICS_PUSH_PREFIX = MODULE_PREFIX + ".metrics-push";

    private static final long REDIS_STATS_POLL_MS = 30_000L;

    private static final String HOSTNAME_VERIFICATION_HTTPS = "HTTPS";

    private static final int MIN_COMMANDS_PER_EVENT_LOOP = 5;

    @Bean
    @ConfigurationProperties(prefix = MODULE_PREFIX)
    IntentiqIdentityProperties intentiqIdentityProperties() {
        return new IntentiqIdentityProperties();
    }

    @Bean
    ConfigResolver intentiqIdentityConfigResolver(JsonMerger jsonMerger, IntentiqIdentityProperties properties) {
        return new ConfigResolver(ObjectMapperProvider.mapper(), jsonMerger, properties);
    }

    @Bean
    @ConditionalOnMissingBean(IdentityStore.class)
    @ConditionalOnProperty(prefix = CACHE_PREFIX, name = "enabled", havingValue = "true")
    @ConditionalOnProperty(prefix = CACHE_PREFIX, name = "provider", havingValue = "redis", matchIfMissing = true)
    RedisIdentityStore intentiqIdentityRedisStore(IntentiqIdentityProperties properties, Vertx vertx) {
        return new RedisIdentityStore(createRedisApi(properties.getRedis(), vertx));
    }

    private static RedisAPI createRedisApi(RedisProperties redis, Vertx vertx) {
        if (redis == null || StringUtils.isBlank(redis.getHost())) {
            throw new IllegalArgumentException(MODULE_PREFIX + ".redis.host is required when cache is enabled");
        }
        if (redis.getPort() == null) {
            throw new IllegalArgumentException(MODULE_PREFIX + ".redis.port is required when cache is enabled");
        }

        final RedisOptions options = new RedisOptions()
                .setType(redis.isCluster() ? RedisClientType.CLUSTER : RedisClientType.STANDALONE)
                .setConnectionString((redis.isSsl() ? "rediss://" : "redis://") + redis.getHost() + ":" + redis.getPort())
                .setMaxPoolSize(redis.getMaxPoolSize())
                .setMaxPoolWaiting(redis.getMaxPoolWaiting());
        if (redis.isSsl()) {
            // Vert.x refuses a TLS connection unless a hostname verification algorithm is set; an empty one
            // turns the check off.
            final NetClientOptions netClientOptions = options.getNetClientOptions()
                    .setHostnameVerificationAlgorithm(redis.isVerifyHostname() ? HOSTNAME_VERIFICATION_HTTPS : "");
            if (StringUtils.isNotBlank(redis.getCaCertPath())) {
                netClientOptions.setTrustOptions(new PemTrustOptions().addCertPath(redis.getCaCertPath()));
            }
        }
        if (StringUtils.isNotBlank(redis.getUsername())) {
            options.setUser(redis.getUsername());
        }
        if (StringUtils.isNotBlank(redis.getPassword())) {
            options.setPassword(redis.getPassword());
        }

        return RedisAPI.api(Redis.createClient(vertx, options));
    }

    @Bean
    @ConditionalOnMissingBean(IdentityStore.class)
    @ConditionalOnProperty(prefix = CACHE_PREFIX, name = "enabled", havingValue = "true")
    @ConditionalOnProperty(prefix = CACHE_PREFIX, name = "provider", havingValue = "aerospike")
    AerospikeIdentityStore intentiqIdentityAerospikeStore(IntentiqIdentityProperties properties, Vertx vertx) {
        final AerospikeProperties aerospike = properties.getAerospike();
        if (aerospike == null
                || StringUtils.isAnyBlank(aerospike.getHost(), aerospike.getNamespace(), aerospike.getSet())) {

            throw new IllegalArgumentException(MODULE_PREFIX
                    + ".aerospike.host, namespace and set are required when cache.provider is aerospike");
        }

        final EventLoopGroup eventLoopGroup = ((VertxInternal) vertx).nettyEventLoopGroup();
        final int eventLoopCount = IterableUtils.size(eventLoopGroup);
        final int connectionsPerEventLoop = Math.max(
                MIN_COMMANDS_PER_EVENT_LOOP, aerospike.getMaxConnectionsPerNode() / eventLoopCount);

        // Commands over the event loop's share of connections wait for a free one instead of failing.
        final EventPolicy eventPolicy = new EventPolicy();
        eventPolicy.maxCommandsInProcess = connectionsPerEventLoop;

        // The client cannot detect the NIO transport when the optional Netty transports are not on the classpath.
        final NettyEventLoops eventLoops = vertx.isNativeTransportEnabled()
                ? new NettyEventLoops(eventPolicy, eventLoopGroup)
                : new NettyEventLoops(eventPolicy, eventLoopGroup, EventLoopType.NETTY_NIO);

        final ClientPolicy clientPolicy = new ClientPolicy();
        clientPolicy.eventLoops = eventLoops;
        clientPolicy.failIfNotConnected = false;
        clientPolicy.timeout = aerospike.getConnectTimeoutMs();
        clientPolicy.asyncMaxConnsPerNode = connectionsPerEventLoop * eventLoopCount;
        if (StringUtils.isNotBlank(aerospike.getUser())) {
            clientPolicy.user = aerospike.getUser();
            clientPolicy.password = aerospike.getPassword();
        }

        return new AerospikeIdentityStore(
                new AerospikeClient(clientPolicy, new Host(aerospike.getHost(), aerospike.getPort())),
                eventLoops,
                vertx,
                aerospike.getNamespace(),
                aerospike.getSet(),
                aerospike.getTimeoutMs());
    }

    @Bean
    @ConditionalOnProperty(prefix = CACHE_PREFIX, name = "enabled", havingValue = "true")
    IdentityCache intentiqIdentityCache(IntentiqIdentityProperties properties,
                                        IdentityStore identityStore,
                                        JacksonMapper mapper,
                                        IntentiqIdentityMetrics metrics) {

        final CacheProperties cache = properties.getCache();
        final CacheTtlPolicy ttlPolicy = new CacheTtlPolicy(
                cache.getTtlseconds() * 1000L,
                cache.getTtlCeilingFirstPartySeconds() * 1000L,
                cache.getTtlCeilingThirdPartySeconds() * 1000L,
                cache.getTtlCeilingDeviceSeconds() * 1000L,
                cache.getNegativeTtlSeconds() * 1000L,
                cache.getInProgressTtlSeconds() * 1000L);

        return new IdentityCache(
                properties.getCacheMaxSize(), ttlPolicy, identityStore, mapper, metrics, cache.getL2TimeoutMs());
    }

    @Bean
    @ConditionalOnBean(RedisIdentityStore.class)
    RedisStatsReporter intentiqIdentityRedisStatsReporter(RedisIdentityStore redisIdentityStore,
                                                          Vertx vertx,
                                                          IntentiqIdentityMetrics metrics) {

        return new RedisStatsReporter(redisIdentityStore, vertx, metrics, REDIS_STATS_POLL_MS);
    }

    @Bean
    @ConditionalOnProperty(
            prefix = MODULE_PREFIX, name = "metrics-enabled", havingValue = "true", matchIfMissing = true)
    IntentiqIdentityMetrics intentiqIdentityMetrics(MetricRegistry metricRegistry) {
        return new IntentiqIdentityMetrics(metricRegistry);
    }

    @Bean
    @ConditionalOnProperty(
            prefix = MODULE_PREFIX, name = "metrics-enabled", havingValue = "true", matchIfMissing = true)
    @ConditionalOnExpression("!'${" + METRICS_PUSH_PREFIX + ".url:}'.isBlank()"
            + " and !'${" + METRICS_PUSH_PREFIX + ".token:}'.isBlank()")
    MetricsPusher intentiqIdentityMetricsPusher(IntentiqIdentityProperties properties,
                                                MetricRegistry metricRegistry,
                                                IntentiqIdentityMetrics metrics,
                                                Vertx vertx,
                                                HttpClient httpClient) {

        final MetricsPushProperties push = properties.getMetricsPush();
        if (push.getIntervalSeconds() <= 0 || push.getTimeoutMs() <= 0) {
            throw new IllegalArgumentException(
                    METRICS_PUSH_PREFIX + ".interval-seconds and timeout-ms must be positive");
        }

        return new MetricsPusher(metricRegistry, metrics, vertx, httpClient, push.getUrl(), push.getToken(),
                MetricsPusher.resolveInstance(push.getInstance()),
                push.getIntervalSeconds() * 1000L, push.getTimeoutMs());
    }

    @Bean
    @ConditionalOnMissingBean(IntentiqIdentityMetrics.class)
    IntentiqIdentityMetrics noopIntentiqIdentityMetrics() {
        return new NoopIntentiqIdentityMetrics();
    }

    @Bean
    IntentiqIdentityModule intentiqIdentityModule(ConfigResolver configResolver,
                                                  HttpClient httpClient,
                                                  JacksonMapper mapper,
                                                  Vertx vertx,
                                                  IntentiqIdentityMetrics metrics,
                                                  IntentiqIdentityProperties properties,
                                                  UserFpdActivityMask userFpdActivityMask,
                                                  @Autowired(required = false) IdentityCache identityCache) {

        final FirstPartyKeyExtractor keyExtractor =
                new FirstPartyKeyExtractor(properties.getCache().getMaxKeys());
        final ActivityControls activityControls = new ActivityControls(userFpdActivityMask);

        return new IntentiqIdentityModule(List.of(
                new IntentiqIdentityEntrypointHook(mapper),
                new IntentiqIdentityRawAuctionRequestHook(),
                new IntentiqIdentityProcessedAuctionRequestHook(
                        configResolver,
                        httpClient,
                        mapper,
                        vertx,
                        identityCache,
                        keyExtractor,
                        metrics,
                        activityControls),
                new IntentiqIdentityAuctionResponseHook(
                        configResolver, httpClient, mapper, metrics, activityControls)));
    }
}
