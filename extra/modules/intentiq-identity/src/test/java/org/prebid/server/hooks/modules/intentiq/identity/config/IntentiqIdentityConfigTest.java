package org.prebid.server.hooks.modules.intentiq.identity.config;

import com.codahale.metrics.MetricRegistry;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.internal.VertxInternal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdActivityMask;
import org.prebid.server.hooks.modules.intentiq.identity.cache.AerospikeIdentityStore;
import org.prebid.server.hooks.modules.intentiq.identity.cache.IdentityCache;
import org.prebid.server.hooks.modules.intentiq.identity.cache.IdentityStore;
import org.prebid.server.hooks.modules.intentiq.identity.cache.RedisIdentityStore;
import org.prebid.server.hooks.modules.intentiq.identity.cache.RedisStatsReporter;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.metric.MetricsPusher;
import org.prebid.server.hooks.modules.intentiq.identity.metric.NoopIntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.AerospikeProperties;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.IntentiqIdentityProperties;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.RedisProperties;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityAuctionResponseHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityEntrypointHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityModule;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityProcessedAuctionRequestHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityRawAuctionRequestHook;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ConfigResolver;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.json.JsonMerger;
import org.prebid.server.json.ObjectMapperProvider;
import org.prebid.server.vertx.Initializable;
import org.prebid.server.vertx.httpclient.HttpClient;
import org.springframework.beans.factory.UnsatisfiedDependencyException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
public class IntentiqIdentityConfigTest {

    private static final JacksonMapper MAPPER = new JacksonMapper(ObjectMapperProvider.mapper());

    @Mock
    private HttpClient httpClient;

    @Mock
    private Vertx vertx;

    private final IntentiqIdentityConfig target = new IntentiqIdentityConfig();

    @Test
    public void propertiesBeanShouldBeCreated() {
        assertThat(target.intentiqIdentityProperties()).isInstanceOf(IntentiqIdentityProperties.class);
    }

    @Test
    public void configResolverBeanShouldBeCreated() {
        assertThat(target.intentiqIdentityConfigResolver(new JsonMerger(MAPPER), new IntentiqIdentityProperties()))
                .isInstanceOf(ConfigResolver.class);
    }

    @Test
    public void moduleBeanShouldExposeProcessedAuctionRequestHookUnderModuleCode() {
        // given
        final ConfigResolver configResolver =
                new ConfigResolver(MAPPER.mapper(), new JsonMerger(MAPPER), new IntentiqIdentityProperties());

        // when
        final IntentiqIdentityModule module = target.intentiqIdentityModule(
                configResolver,
                httpClient,
                MAPPER,
                vertx,
                new IntentiqIdentityMetrics(new MetricRegistry()),
                new IntentiqIdentityProperties(),
                mock(UserFpdActivityMask.class),
                mock(IdentityCache.class));

        // then
        assertThat(module.code()).isEqualTo(IntentiqIdentityModule.CODE);
        assertThat(module.hooks()).hasExactlyElementsOfTypes(
                IntentiqIdentityEntrypointHook.class,
                IntentiqIdentityRawAuctionRequestHook.class,
                IntentiqIdentityProcessedAuctionRequestHook.class,
                IntentiqIdentityAuctionResponseHook.class);
    }

    @Test
    public void metricsBeanShouldBeCreated() {
        assertThat(target.intentiqIdentityMetrics(new MetricRegistry()))
                .isInstanceOf(IntentiqIdentityMetrics.class);
    }

    @Test
    public void noopMetricsBeanShouldBeCreated() {
        assertThat(target.noopIntentiqIdentityMetrics())
                .isInstanceOf(NoopIntentiqIdentityMetrics.class);
    }

    @Test
    public void redisStoreBeanShouldFailWhenHostMissing() {
        // given
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setRedis(new RedisProperties());

        // when and then
        assertThatThrownBy(() -> target.intentiqIdentityRedisStore(properties, vertx))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void aerospikeStoreBeanShouldFailWhenNamespaceMissing() {
        // given
        final AerospikeProperties aerospike = new AerospikeProperties();
        aerospike.setHost("localhost");
        aerospike.setSet("iiq");
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setAerospike(aerospike);

        // when and then
        assertThatThrownBy(() -> target.intentiqIdentityAerospikeStore(properties, vertx))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("namespace");
    }

    @Test
    public void redisStoreBeanShouldFailWhenPortMissing() {
        // given
        final RedisProperties redis = new RedisProperties();
        redis.setHost("localhost");
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setRedis(redis);

        // when and then
        assertThatThrownBy(() -> target.intentiqIdentityRedisStore(properties, vertx))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void redisStatsReporterBeanShouldReturnReporterWhenStoreIsRedis() {
        // given
        final RedisIdentityStore store = mock(RedisIdentityStore.class);

        // when
        final RedisStatsReporter reporter = target.intentiqIdentityRedisStatsReporter(
                store, vertx, new IntentiqIdentityMetrics(new MetricRegistry()));

        // then
        assertThat(reporter).isNotNull();
    }

    @Test
    public void redisStoreBeanShouldBeBuiltWhenPasswordConfigured() {
        // given
        final Vertx realVertx = Vertx.vertx();
        final RedisProperties redis = new RedisProperties();
        redis.setHost("redis.internal");
        redis.setPort(6390);
        redis.setPassword("s3cret");
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setRedis(redis);

        try {
            // when and then
            assertThat(target.intentiqIdentityRedisStore(properties, realVertx)).isNotNull();
        } finally {
            realVertx.close();
        }
    }

    @Test
    public void redisStoreBeanShouldBeBuiltWhenTlsClusterConfigured() {
        // given
        final Vertx realVertx = Vertx.vertx();
        final RedisProperties redis = new RedisProperties();
        redis.setHost("clustercfg.redis.internal");
        redis.setPort(6379);
        redis.setSsl(true);
        redis.setVerifyHostname(false);
        redis.setCaCertPath("/etc/ssl/redis-ca.pem");
        redis.setCluster(true);
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setRedis(redis);

        try {
            // when and then
            assertThat(target.intentiqIdentityRedisStore(properties, realVertx)).isNotNull();
        } finally {
            realVertx.close();
        }
    }

    @Test
    public void identityStoreAndCacheBeansShouldBeBuiltWhenRedisConfigured() {
        // given
        final Vertx realVertx = Vertx.vertx();
        final RedisProperties redis = new RedisProperties();
        redis.setHost("redis.internal");
        redis.setPort(6390);
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setRedis(redis);

        try {
            // when
            final IdentityStore store = target.intentiqIdentityRedisStore(properties, realVertx);
            final IdentityCache cache = target.intentiqIdentityCache(
                    properties, store, MAPPER, new IntentiqIdentityMetrics(new MetricRegistry()));

            // then
            assertThat(store).isNotNull();
            assertThat(cache).isNotNull();
        } finally {
            realVertx.close();
        }
    }

    @Test
    public void contextShouldHaveRedisStoreAndStatsReporterWhenProviderIsNotSet() {
        // when and then
        runWithContext(Map.of("cache.enabled", "true", "redis.host", "localhost", "redis.port", "1"), context -> {
            assertThat(context.getBean(IdentityStore.class)).isInstanceOf(RedisIdentityStore.class);
            assertThat(context.getBeansOfType(RedisStatsReporter.class)).hasSize(1);
        });
    }

    @Test
    public void contextShouldHaveAerospikeStoreAndNoStatsReporterWhenProviderIsAerospike() {
        // when and then
        runWithContext(aerospikeProperties(), context -> {
            assertThat(context.getBean(IdentityStore.class)).isInstanceOf(AerospikeIdentityStore.class);
            assertThat(context.getBeansOfType(RedisStatsReporter.class)).isEmpty();
        });
    }

    @Test
    public void contextShouldHaveAerospikeStoreWhenThereAreMoreEventLoopsThanConnections() {
        // given
        final Map<String, Object> properties = new HashMap<>(aerospikeProperties());
        properties.put("aerospike.max-connections-per-node", "1");

        // when and then
        runWithContext(properties, context ->
                assertThat(context.getBean(IdentityStore.class)).isInstanceOf(AerospikeIdentityStore.class));
    }

    @Test
    public void contextShouldKeepVertxEventLoopsRunningWhenAerospikeStoreIsClosed() {
        // when and then
        runWithContext(aerospikeProperties(), context -> {
            context.getBean(AerospikeIdentityStore.class).close();

            final VertxInternal contextVertx = (VertxInternal) context.getBean(Vertx.class);
            assertThat(contextVertx.nettyEventLoopGroup().isShuttingDown()).isFalse();
        });
    }

    @Test
    public void contextShouldFailWhenProviderIsUnknown() {
        // when and then
        assertThatThrownBy(() -> runWithContext(
                Map.of("cache.enabled", "true", "cache.provider", "memcached"), context -> { }))
                .isInstanceOf(UnsatisfiedDependencyException.class)
                .hasMessageContaining(IdentityStore.class.getName());
    }

    @Test
    public void contextShouldKeepCustomStoreWhenProvided() {
        // given
        final IdentityStore customStore = mock(IdentityStore.class);

        // when and then
        runWithContext(
                Map.of("cache.enabled", "true"),
                context -> context.registerBean(IdentityStore.class, () -> customStore),
                context -> {
                    assertThat(context.getBean(IdentityStore.class)).isSameAs(customStore);
                    assertThat(context.getBeansOfType(RedisStatsReporter.class)).isEmpty();
                });
    }

    @Test
    public void contextShouldHaveNoStoreWhenCacheIsDisabled() {
        // when and then
        runWithContext(Collections.emptyMap(), context -> {
            assertThat(context.getBeansOfType(IdentityStore.class)).isEmpty();
            assertThat(context.getBeansOfType(IdentityCache.class)).isEmpty();
            assertThat(context.getBeansOfType(IntentiqIdentityModule.class)).hasSize(1);
        });
    }

    @Test
    public void contextShouldHaveInitializableMetricsPusherWhenUrlAndTokenAreSet() {
        // when and then
        runWithContext(metricsPushProperties("https://push.example.com", "token"), context ->
                assertThat(context.getBeansOfType(Initializable.class).values())
                        .hasExactlyElementsOfTypes(MetricsPusher.class));
    }

    @Test
    public void contextShouldHaveNoMetricsPusherWhenUrlAndTokenAreNotSet() {
        // when and then
        runWithContext(Collections.emptyMap(), context ->
                assertThat(context.getBeansOfType(MetricsPusher.class)).isEmpty());
    }

    @Test
    public void contextShouldHaveNoMetricsPusherWhenUrlIsBlank() {
        // when and then
        runWithContext(metricsPushProperties(" ", "token"), context ->
                assertThat(context.getBeansOfType(MetricsPusher.class)).isEmpty());
    }

    @Test
    public void contextShouldHaveNoMetricsPusherWhenTokenIsBlank() {
        // when and then
        runWithContext(metricsPushProperties("https://push.example.com", ""), context ->
                assertThat(context.getBeansOfType(MetricsPusher.class)).isEmpty());
    }

    @Test
    public void contextShouldHaveNoMetricsPusherWhenMetricsAreDisabled() {
        // given
        final Map<String, Object> properties = new HashMap<>(
                metricsPushProperties("https://push.example.com", "token"));
        properties.put("metrics-enabled", "false");

        // when and then
        runWithContext(properties, context ->
                assertThat(context.getBeansOfType(MetricsPusher.class)).isEmpty());
    }

    private static Map<String, Object> metricsPushProperties(String url, String token) {
        return Map.of("metrics-push.url", url, "metrics-push.token", token);
    }

    private static Map<String, Object> aerospikeProperties() {
        return Map.of(
                "cache.enabled", "true",
                "cache.provider", "aerospike",
                "aerospike.host", "localhost",
                "aerospike.port", "1",
                "aerospike.namespace", "ns",
                "aerospike.set", "iiq");
    }

    private void runWithContext(Map<String, Object> moduleProperties,
                                Consumer<AnnotationConfigApplicationContext> assertions) {

        runWithContext(moduleProperties, context -> { }, assertions);
    }

    private void runWithContext(Map<String, Object> moduleProperties,
                                Consumer<AnnotationConfigApplicationContext> customizer,
                                Consumer<AnnotationConfigApplicationContext> assertions) {

        final Map<String, Object> properties = new HashMap<>();
        properties.put("hooks.intentiq-identity.enabled", "true");
        moduleProperties.forEach((name, value) -> properties.put("hooks.modules.intentiq-identity." + name, value));

        final Vertx realVertx = Vertx.vertx(new VertxOptions().setPreferNativeTransport(true));
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
            context.registerBean(Vertx.class, () -> realVertx);
            context.registerBean(HttpClient.class, () -> httpClient);
            context.registerBean(JacksonMapper.class, () -> MAPPER);
            context.registerBean(JsonMerger.class, () -> new JsonMerger(MAPPER));
            context.registerBean(MetricRegistry.class, () -> new MetricRegistry());
            context.registerBean(UserFpdActivityMask.class, () -> mock(UserFpdActivityMask.class));
            customizer.accept(context);
            context.register(PropertiesBindingConfiguration.class, IntentiqIdentityConfig.class);
            context.refresh();

            assertions.accept(context);
        } finally {
            realVertx.close();
        }
    }

    @Configuration
    @EnableConfigurationProperties
    static class PropertiesBindingConfiguration {
    }
}
