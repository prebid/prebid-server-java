package org.prebid.server.hooks.modules.intentiq.identity.v1;

import com.codahale.metrics.MetricRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.BrandVersion;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Eid;
import com.iab.openrtb.request.Regs;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.Uid;
import com.iab.openrtb.request.User;
import com.iab.openrtb.request.UserAgent;
import io.vertx.core.Context;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.internal.VertxInternal;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.prebid.server.auction.model.AuctionContext;
import org.prebid.server.auction.model.debug.DebugContext;
import org.prebid.server.hooks.execution.v1.auction.AuctionRequestPayloadImpl;
import org.prebid.server.activity.Activity;
import org.prebid.server.activity.infrastructure.ActivityInfrastructure;
import org.prebid.server.auction.IpAddressHelper;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdActivityMask;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdTcfMask;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ActivityControls;
import org.prebid.server.hooks.modules.intentiq.identity.cache.CacheKey;
import org.prebid.server.hooks.modules.intentiq.identity.cache.CacheResult;
import org.prebid.server.hooks.modules.intentiq.identity.cache.IdentityCache;
import org.prebid.server.hooks.modules.intentiq.identity.cache.KeyType;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.model.IntentiqIdentityModuleContext;
import org.prebid.server.hooks.modules.intentiq.identity.model.RequestPartnerContext;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.IntentiqIdentityProperties;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ConfigResolver;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.FirstPartyKeyExtractor;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.InvocationResult;
import org.prebid.server.hooks.v1.InvocationStatus;
import org.prebid.server.hooks.v1.PayloadUpdate;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.json.JsonMerger;
import org.prebid.server.json.ObjectMapperProvider;
import org.prebid.server.proto.openrtb.ext.request.ExtRegs;
import org.prebid.server.proto.openrtb.ext.request.ExtRequest;
import org.prebid.server.proto.openrtb.ext.request.ExtRequestPrebid;
import org.prebid.server.proto.openrtb.ext.request.ExtUser;
import org.prebid.server.proto.openrtb.ext.request.TraceLevel;
import org.prebid.server.vertx.httpclient.HttpClient;
import org.prebid.server.vertx.httpclient.model.HttpClientResponse;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class IntentiqIdentityProcessedAuctionRequestHookTest {

    private static final JacksonMapper MAPPER = new JacksonMapper(ObjectMapperProvider.mapper());
    private static final JsonMerger MERGER = new JsonMerger(MAPPER);
    private static final String API_ENDPOINT = "https://dev.example.com/resolve";
    private static final String EIDS_BODY =
            "{\"data\":{\"eids\":[{\"source\":\"intentiq.com\",\"uids\":[{\"id\":\"abc\",\"atype\":1}]}]}}";
    private static final String EMPTY_BODY = "{\"data\":{\"eids\":[]}}";
    private static final String PREFIX = "modules.module.intentiq-identity.custom.";

    private static Vertx vertx;

    @Mock
    private HttpClient httpClient;

    @Mock
    private AuctionInvocationContext invocationContext;

    @Captor
    private ArgumentCaptor<String> urlCaptor;

    @Captor
    private ArgumentCaptor<MultiMap> headersCaptor;

    private final MetricRegistry metricRegistry = new MetricRegistry();
    private final IntentiqIdentityMetrics metrics = new IntentiqIdentityMetrics(metricRegistry);
    private final ActivityControls activityControls = new ActivityControls(
            new UserFpdActivityMask(new UserFpdTcfMask(new IpAddressHelper(64, 56, List.of()))));

    @BeforeAll
    public static void setUpVertx() {
        vertx = Vertx.vertx();
    }

    @AfterAll
    public static void tearDownVertx() {
        vertx.close();
    }

    @BeforeEach
    public void setUp() {
        when(invocationContext.accountConfig()).thenReturn(MAPPER.mapper().createObjectNode());
    }

    private long counter(String name) {
        return metricRegistry.counter("modules.module.intentiq-identity.custom." + name + "_123").getCount();
    }

    private IntentiqIdentityProcessedAuctionRequestHook target(String apiEndpoint, String partnerId) {
        return target(apiEndpoint, partnerId, null);
    }

    private IntentiqIdentityProcessedAuctionRequestHook target(String apiEndpoint,
                                                               String partnerId,
                                                               IdentityCache cache) {

        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setApiEndpoint(apiEndpoint);
        properties.setPartnerId(partnerId);
        properties.setTimeout(1000L);
        if (cache != null) {
            properties.getCache().setEnabled(true);
        }
        final ConfigResolver configResolver = new ConfigResolver(MAPPER.mapper(), MERGER, properties);
        return new IntentiqIdentityProcessedAuctionRequestHook(
                configResolver,
                httpClient,
                MAPPER,
                vertx,
                cache,
                new FirstPartyKeyExtractor(10),
                metrics,
                activityControls);
    }

    @Test
    public void codeShouldReturnExpectedValue() {
        assertThat(target(API_ENDPOINT, "123").code())
                .isEqualTo("intentiq-identity-processed-auction-request-hook");
    }

    @Test
    public void callShouldEnrichUserEidsWhenApiReturnsEids() {
        // given
        givenResponse(EIDS_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder().build());

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(payload, invocationContext).result();

        // then
        assertThat(result.status()).isEqualTo(InvocationStatus.success);
        assertThat(result.action()).isEqualTo(InvocationAction.update);
        final Eid enriched = applyUpdate(result, payload).getUser().getEids().getFirst();
        assertThat(enriched.getSource()).isEqualTo("intentiq.com");
        assertThat(enriched.getUids().getFirst().getId()).isEqualTo("abc");
    }

    @Test
    public void callShouldFallBackToGlobalPropertiesWhenAccountConfigIsNull() {
        // given
        givenResponse(EIDS_BODY);
        when(invocationContext.accountConfig()).thenReturn(null);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder().build());

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(payload, invocationContext).result();

        // then
        assertThat(result.status()).isEqualTo(InvocationStatus.success);
        assertThat(result.action()).isEqualTo(InvocationAction.update);
        assertThat(applyUpdate(result, payload).getUser().getEids().getFirst().getSource())
                .isEqualTo("intentiq.com");
    }

    @Test
    public void callShouldAppendResolvedEidsAfterExistingUserEids() {
        // given
        givenResponse(EIDS_BODY);
        final Eid existing = Eid.builder()
                .source("pubcid.org")
                .uids(singletonList(Uid.builder().id("existing-uid").build()))
                .build();
        final BidRequest bidRequest = BidRequest.builder()
                .user(User.builder().eids(singletonList(existing)).build())
                .build();
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(bidRequest);

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(payload, invocationContext).result();

        // then
        assertThat(applyUpdate(result, payload).getUser().getEids())
                .extracting(Eid::getSource)
                .containsExactly("pubcid.org", "intentiq.com");
    }

    @Test
    public void callShouldSendGetWithConstantsPartnerAndSrvrReq() {
        // given
        givenCapturedResponse();

        // when
        target(API_ENDPOINT, "partner-42").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext);

        // then
        assertThat(urlCaptor.getValue())
                .isEqualTo(API_ENDPOINT + "?at=39&mi=10&dpi=partner-42&pt=17&dpn=1&srvrReq=true&source=pbjv");
    }

    @Test
    public void callShouldApplyAccountLevelPartnerIdOverride() {
        // given
        givenCapturedResponse();
        final ObjectNode account = MAPPER.mapper().createObjectNode().put("partner-id", "acct-9");
        when(invocationContext.accountConfig()).thenReturn(account);

        // when
        target(API_ENDPOINT, "global-1").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&dpi=acct-9");
    }

    @Test
    public void callShouldAppendDeviceIpIpv6AndUserAgent() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ip("125.253.50.47").ipv6("2001:db8::1").ua("Mozilla/5.0 (iPhone)").build())
                .build();

        // when
        target(API_ENDPOINT, "383342646").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue())
                .isEqualTo(API_ENDPOINT + "?at=39&mi=10&dpi=383342646&pt=17&dpn=1&srvrReq=true&source=pbjv"
                        + "&ip=125.253.50.47&ipv6=2001%3Adb8%3A%3A1&uas=Mozilla%2F5.0%20%28iPhone%29");
    }

    @Test
    public void callShouldSendDeviceIfaAsPcidWithIdtype4ForMobile() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ifa("maid-AbC").devicetype(1).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&pcid=maid-AbC&idtype=4");
    }

    @Test
    public void callShouldUppercasePcidAndSendIdtype8ForCtv() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ifa("rida-abc").devicetype(3).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&pcid=RIDA-ABC&idtype=8");
    }

    @Test
    public void callShouldNotSendPcidWhenLimitAdTracking() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ifa("maid-1").lmt(1).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).doesNotContain("pcid").doesNotContain("idtype");
    }

    @Test
    public void callShouldSendSiteDomainAsRef() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder().site(Site.builder().domain("example.com").build()).build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&ref=example.com");
    }

    @Test
    public void callShouldSendExistingIiqUniversalIdAsIiquid() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .user(User.builder().eids(singletonList(Eid.builder()
                        .source("intentiq.com")
                        .uids(singletonList(Uid.builder().id("IIQ-UID-1").build()))
                        .build())).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&iiquid=IIQ-UID-1");
    }

    @Test
    public void callShouldAppendGdprUsPrivacyAndGppAsQueryParamsFromTopLevelFields() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .regs(Regs.builder().gdpr(1).usPrivacy("1YNN").gpp("DBABMA~CONSENT").gppSid(List.of(2, 6)).build())
                .user(User.builder().consent("CO-TCF-STRING").build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue())
                .contains("&gdpr=1")
                .contains("&us_privacy=1YNN")
                .contains("&gpp=DBABMA%7ECONSENT")
                .contains("&gpp_sid=2%2C6")
                .doesNotContain("gdpr_consent");
        assertThat(headersCaptor.getValue().get("gdpr-consent")).isEqualTo("CO-TCF-STRING");
    }

    @Test
    public void callShouldSendConsentInHeaderFromUserExtFallback() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .regs(Regs.builder().ext(ExtRegs.of(1, "1NYN", null, null)).build())
                .user(User.builder().ext(ExtUser.builder().consent("EXT-TCF-STRING").build()).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue())
                .contains("&gdpr=1")
                .contains("&us_privacy=1NYN")
                .doesNotContain("gdpr_consent");
        assertThat(headersCaptor.getValue().get("gdpr-consent")).isEqualTo("EXT-TCF-STRING");
    }

    @Test
    public void callShouldNotAppendConsentParamsOrHeaderWhenAbsent() {
        // given
        givenCapturedResponse();

        // when
        target(API_ENDPOINT, "123").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext);

        // then
        assertThat(urlCaptor.getValue())
                .doesNotContain("gdpr")
                .doesNotContain("us_privacy")
                .doesNotContain("gpp");
        assertThat(headersCaptor.getValue().get("gdpr-consent")).isNull();
    }

    @Test
    public void callShouldAppendUaHintsFromDeviceSuaInUhParam() throws Exception {
        // given
        givenCapturedResponse();
        final UserAgent sua = UserAgent.builder()
                .source(2)
                .browsers(List.of(
                        new BrandVersion("Chromium", List.of("108", "0", "5359", "125"), null),
                        new BrandVersion("Google Chrome", List.of("108", "0", "5359", "125"), null),
                        new BrandVersion("Not?A_Brand", List.of("8", "0", "0", "0"), null)))
                .platform(new BrandVersion("Windows", List.of("15", "0", "0"), null))
                .mobile(0)
                .architecture("x86")
                .bitness("64")
                .build();
        final BidRequest bidRequest = BidRequest.builder().device(Device.builder().sua(sua).build()).build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        final JsonNode uh = MAPPER.mapper().readTree(extractParam(urlCaptor.getValue(), "uh"));
        assertThat(uh.get("0").asText())
                .isEqualTo("\"Chromium\";v=\"108\", \"Google Chrome\";v=\"108\", \"Not?A_Brand\";v=\"8\"");
        assertThat(uh.get("8").asText()).isEqualTo("\"Chromium\";v=\"108.0.5359.125\", "
                + "\"Google Chrome\";v=\"108.0.5359.125\", \"Not?A_Brand\";v=\"8.0.0.0\"");
        assertThat(uh.get("1").asText()).isEqualTo("?0");
        assertThat(uh.get("2").asText()).isEqualTo("\"Windows\"");
        assertThat(uh.get("3").asText()).isEqualTo("\"x86\"");
        assertThat(uh.get("4").asText()).isEqualTo("\"64\"");
        assertThat(uh.get("6").asText()).isEqualTo("\"15.0.0\"");
        assertThat(uh.has("5")).isFalse();
        assertThat(uh.has("7")).isFalse();
    }

    @Test
    public void callShouldNotAppendUhWhenSuaSourceIsNotHighEntropy() {
        // given
        givenCapturedResponse();
        final UserAgent sua = UserAgent.builder()
                .source(1)
                .browsers(List.of(new BrandVersion("Chrome", List.of("120"), null)))
                .build();
        final BidRequest bidRequest = BidRequest.builder().device(Device.builder().sua(sua).build()).build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).doesNotContain("uh=");
    }

    @Test
    public void callShouldCarryTerminationCauseFromResponseInModuleContext() {
        // given
        givenResponse("{\"data\":{\"eids\":[{\"source\":\"intentiq.com\",\"uids\":[{\"id\":\"abc\"}]}]},\"tc\":5}");

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        final IntentiqIdentityModuleContext ctx = (IntentiqIdentityModuleContext) result.moduleContext();
        assertThat(ctx.abTestUuid()).isNull();
        assertThat(ctx.terminationCause()).isEqualTo(5L);
    }

    @Test
    public void callShouldTreatEmptyStringDataAsValidEmptyResponseNotApiError() {
        // given
        givenResponse("{\"adt\":4,\"ct\":2,\"data\":\"\",\"cttl\":600000,\"tc\":36}");

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(counter("api.success")).isEqualTo(1);
        assertThat(counter("api.error")).isZero();
        assertThat(counter("eids.none")).isEqualTo(1);
        assertThat(counter("tc.36")).isEqualTo(1);
    }

    @Test
    public void callShouldPassResponseCttlToNegativeCacheOnMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse("{\"data\":{\"eids\":[]},\"cttl\":600000}");
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        verify(cache).putNegative(any(), any(), any(), eq(600_000L));
    }

    @Test
    public void callShouldReturnNoActionWhenApiReturnsNoEids() {
        // given
        givenResponse(EMPTY_BODY);

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(result.payloadUpdate()).isNull();
    }

    @Test
    public void callShouldReturnNoActionWhenHttpCallFails() {
        // given
        when(httpClient.get(any(), any(), anyLong()))
                .thenReturn(Future.failedFuture(new RuntimeException("boom")));

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext);

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(future.result().action()).isEqualTo(InvocationAction.no_action);
    }

    @Test
    public void callShouldReturnNoActionAndSkipHttpWhenApiEndpointBlank() {
        // when
        final InvocationResult<AuctionRequestPayload> result = target(null, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldUseCachedEidsAndSkipHttpOnCacheHit() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        final Eid cached = Eid.builder()
                .source("intentiq.com")
                .uids(singletonList(Uid.builder().id("cached-uid").build()))
                .build();
        when(cache.get(any()))
                .thenReturn(Future.succeededFuture(
                        CacheResult.hit(singletonList(cached), null, null, KeyType.FIRST_PARTY, CacheResult.Layer.L1)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.update);
        assertThat(applyUpdate(result, payload).getUser().getEids()).containsExactly(cached);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldFetchAndPopulateCacheOnMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse(EIDS_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.update);
        verify(cache).put(any(), any(), any(), any(), anyLong());
    }

    @Test
    public void callShouldWriteNegativeCacheEntryWhenApiReturnsNoEidsOnMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse(EMPTY_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        verify(cache).putNegative(any(), any(), any(), eq(0L));
    }

    @Test
    public void callShouldReturnNoActionAndSkipHttpOnNegativeCacheHit() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(
                CacheResult.negative(null, null, KeyType.FIRST_PARTY, CacheResult.Layer.L2)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(counter("cache.l2.negative.hit.first_party")).isEqualTo(1);
        assertThat(counter("cache.miss.first_party")).isEqualTo(1);
        assertThat(counter("cache.l1.hit.first_party")).isZero();
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldIncrementApiSuccessAndEnrichedOnEnrichment() {
        // given
        givenResponse(EIDS_BODY);

        // when
        target(API_ENDPOINT, "123").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(counter("api.success")).isEqualTo(1);
        assertThat(counter("enriched")).isEqualTo(1);
    }

    @Test
    public void callShouldRecordRawTerminationCauseFromResponse() {
        // given
        givenResponse("{\"data\":{\"eids\":[]},\"tc\":20}");

        // when
        target(API_ENDPOINT, "123").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(counter("tc.20")).isEqualTo(1);
    }

    @Test
    public void callShouldDropOutOfRangeTerminationCause() {
        // given
        givenResponse("{\"data\":{\"eids\":[]},\"tc\":120088}");

        // when
        target(API_ENDPOINT, "123").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(counter("tc.120088")).isZero();
    }

    @Test
    public void callShouldIncrementApiErrorWhenHttpFails() {
        // given
        when(httpClient.get(any(), any(), anyLong()))
                .thenReturn(Future.failedFuture(new RuntimeException("boom")));

        // when
        target(API_ENDPOINT, "123").call(
                AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(counter("api.error")).isEqualTo(1);
    }

    @Test
    public void callShouldIncrementCacheHitOnCacheHit() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.hit(singletonList(Eid.builder()
                .source("intentiq.com")
                .uids(singletonList(Uid.builder().id("u").build()))
                .build()), null, null, KeyType.FIRST_PARTY, CacheResult.Layer.L1)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(counter("cache.l1.hit.first_party")).isEqualTo(1);
        assertThat(counter("cache.miss.first_party")).isZero();
    }

    @Test
    public void callShouldIncrementCacheMissOnCacheMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse(EIDS_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(counter("cache.miss.first_party")).isEqualTo(1);
        assertThat(counter("cache.l1.hit.first_party")).isZero();
    }

    @Test
    public void callShouldMarkInProgressBeforeFetchingOnCacheMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse(EIDS_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        verify(cache).putInProgress(any());
        verify(httpClient).get(any(), any(), anyLong());
    }

    @Test
    public void callShouldReturnNoActionAndSkipHttpOnInProgressCacheResult() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(
                CacheResult.inProgress(KeyType.FIRST_PARTY, CacheResult.Layer.L1)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        verifyNoInteractions(httpClient);
        verify(cache, never()).putInProgress(any());
    }

    @Test
    public void callShouldIncrementCacheInProgressOnInProgressResult() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(
                CacheResult.inProgress(KeyType.FIRST_PARTY, CacheResult.Layer.L1)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(counter("cache.l1.in_progress.first_party")).isEqualTo(1);
    }

    @Test
    public void callShouldNotSendAllZeroIfaAsPcid() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ifa("00000000-0000-0000-0000-000000000000").lmt(0).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).doesNotContain("pcid").doesNotContain("idtype");
    }

    @Test
    public void callShouldCarryCachedAbTestUuidAndTerminationCauseOnCacheHit() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.hit(singletonList(Eid.builder()
                .source("intentiq.com")
                .uids(singletonList(Uid.builder().id("u").build()))
                .build()), "S2S_cached", 0L, KeyType.FIRST_PARTY, CacheResult.Layer.L2)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        final IntentiqIdentityModuleContext context = (IntentiqIdentityModuleContext) result.moduleContext();
        assertThat(context.abTestUuid()).isEqualTo("S2S_cached");
        assertThat(context.terminationCause()).isEqualTo(0L);
    }

    @Test
    public void callShouldCarryCachedAbTestUuidAndTerminationCauseOnNegativeHit() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(
                CacheResult.negative("S2S_neg", 41L, KeyType.FIRST_PARTY, CacheResult.Layer.L1)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        final IntentiqIdentityModuleContext context = (IntentiqIdentityModuleContext) result.moduleContext();
        assertThat(context.abTestUuid()).isEqualTo("S2S_neg");
        assertThat(context.terminationCause()).isEqualTo(41L);
    }

    @Test
    public void callShouldCacheAbTestUuidAndTerminationCauseOnMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse("{\"data\":{\"eids\":[{\"source\":\"intentiq.com\",\"uids\":[{\"id\":\"abc\"}]}]},"
                + "\"abTestUuid\":\"S2S_fresh\",\"tc\":0,\"cttl\":5000}");
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        verify(cache).put(any(), any(), eq("S2S_fresh"), eq(0L), eq(5000L));
    }

    @Test
    public void callShouldTreatNon2xxAsApiErrorAndCacheNothing() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        when(httpClient.get(any(), any(), anyLong()))
                .thenReturn(Future.succeededFuture(HttpClientResponse.of(503, null, EMPTY_BODY)));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(counter("api.error")).isEqualTo(1);
        assertThat(counter("api.success")).isZero();
        verify(cache, never()).putNegative(any(), any(), any(), anyLong());
        verify(cache, never()).put(any(), any(), any(), any(), anyLong());
        verify(cache).clearInProgress(any());
    }

    @Test
    public void callShouldClearInProgressMarkerWhenHttpCallFailsOnMiss() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        when(httpClient.get(any(), any(), anyLong()))
                .thenReturn(Future.failedFuture(new RuntimeException("timeout")));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        target(API_ENDPOINT, "123", cache).call(payload, invocationContext).result();

        // then
        verify(cache).putInProgress(any());
        verify(cache).clearInProgress(any());
    }

    @Test
    public void callShouldSkipHttpWhenPartnerIdBlank() {
        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, " ")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldSkipHttpWhenGdprAppliesWithoutConsent() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .regs(Regs.builder().gdpr(1).build())
                .user(User.builder().build())
                .build();

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(counter("skip.no_consent")).isEqualTo(1);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldSkipHttpWhenEnrichUfpdIsNotAllowed() {
        // given
        givenDisallowedActivities(Activity.MODIFY_UFDP);
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ip("1.2.3.4").ua("UA").build())
                .build();

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(counter("skip.activity")).isEqualTo(1);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldNotSendEidsDeviceIdOrPreciseIpWhenTransmitActivitiesAreNotAllowed() {
        // given
        givenCapturedResponse();
        givenDisallowedActivities(Activity.TRANSMIT_UFPD, Activity.TRANSMIT_EIDS, Activity.TRANSMIT_GEO);
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ip("1.2.3.4").ua("UA").ifa("maid-1").build())
                .user(User.builder().eids(singletonList(Eid.builder()
                        .source("intentiq.com")
                        .uids(singletonList(Uid.builder().id("IIQ-UID-1").build()))
                        .build())).build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue())
                .contains("&ip=1.2.3.0")
                .doesNotContain("1.2.3.4")
                .doesNotContain("iiquid")
                .doesNotContain("pcid");
    }

    @Test
    public void callShouldSendFullRequestWhenAllActivitiesAreAllowed() {
        // given
        givenCapturedResponse();
        givenDisallowedActivities();
        final BidRequest bidRequest = BidRequest.builder()
                .device(Device.builder().ip("1.2.3.4").ua("UA").ifa("maid-1").build())
                .build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&ip=1.2.3.4").contains("&pcid=maid-1");
    }

    private void givenDisallowedActivities(Activity... disallowed) {
        final ActivityInfrastructure activityInfrastructure = mock(ActivityInfrastructure.class);
        final Set<Activity> disallowedSet = Set.of(disallowed);
        when(activityInfrastructure.isAllowed(any(), any()))
                .thenAnswer(invocation -> !disallowedSet.contains(invocation.<Activity>getArgument(0)));
        when(invocationContext.auctionContext())
                .thenReturn(AuctionContext.builder().activityInfrastructure(activityInfrastructure).build());
    }

    @Test
    public void callShouldSkipHttpWhenCoppaApplies() {
        // given
        final BidRequest bidRequest = BidRequest.builder().regs(Regs.builder().coppa(1).build()).build();

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(counter("skip.coppa")).isEqualTo(1);
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldReturnDebugMessagesWhenVerboseTraceRequested() {
        // given
        givenResponse(EIDS_BODY);
        givenTraceLevel(TraceLevel.verbose);

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(result.debugMessages()).singleElement().asString()
                .startsWith("[enrich] partner 123: 1 eid(s): intentiq.com; source: IntentIQ API");
    }

    @Test
    public void callShouldReturnSkipReasonAsDebugMessageWhenVerboseTraceRequested() {
        // given
        givenTraceLevel(TraceLevel.verbose);
        final BidRequest bidRequest = BidRequest.builder().regs(Regs.builder().coppa(1).build()).build();

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext).result();

        // then
        assertThat(result.debugMessages())
                .containsExactly("[enrich] skipped: regs.coppa=1; no API call, user.eids unchanged");
    }

    @Test
    public void callShouldNotReturnDebugMessagesWithoutVerboseTrace() {
        // given
        givenResponse(EIDS_BODY);
        givenTraceLevel(TraceLevel.basic);

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(AuctionRequestPayloadImpl.of(BidRequest.builder().build()), invocationContext).result();

        // then
        assertThat(result.debugMessages()).isNull();
    }

    private void givenTraceLevel(TraceLevel traceLevel) {
        when(invocationContext.auctionContext()).thenReturn(AuctionContext.builder()
                .debugContext(DebugContext.of(true, false, traceLevel))
                .build());
    }

    @Test
    public void callShouldCallApiWhenGdprDoesNotApplyWithoutConsent() {
        // given
        givenCapturedResponse();
        final BidRequest bidRequest = BidRequest.builder().regs(Regs.builder().gdpr(0).build()).build();

        // when
        target(API_ENDPOINT, "123").call(AuctionRequestPayloadImpl.of(bidRequest), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&gdpr=0");
    }

    @Test
    public void callShouldNotDuplicateEidSourceTheRequestAlreadyCarries() {
        // given
        givenResponse("{\"data\":{\"eids\":[{\"source\":\"intentiq.com\",\"uids\":[{\"id\":\"resolved\"}]},"
                + "{\"source\":\"liveramp.com\",\"uids\":[{\"id\":\"lr\"}]}]}}");
        final Eid pageEid = Eid.builder()
                .source("intentiq.com")
                .uids(singletonList(Uid.builder().id("page-iiq").build()))
                .build();
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder()
                .user(User.builder().eids(singletonList(pageEid)).build())
                .build());

        // when
        final InvocationResult<AuctionRequestPayload> result = target(API_ENDPOINT, "123")
                .call(payload, invocationContext).result();

        // then
        final List<Eid> eids = applyUpdate(result, payload).getUser().getEids();
        assertThat(eids).extracting(Eid::getSource).containsExactly("intentiq.com", "liveramp.com");
        assertThat(eids.getFirst().getUids().getFirst().getId()).isEqualTo("page-iiq");
    }

    @Test
    public void callShouldJoinResolutionAlreadyInFlightForTheSameUser() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        final Promise<HttpClientResponse> apiResponse = Promise.promise();
        when(httpClient.get(any(), any(), anyLong())).thenReturn(apiResponse.future());
        final IntentiqIdentityProcessedAuctionRequestHook hook = target(API_ENDPOINT, "123", cache);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final Future<InvocationResult<AuctionRequestPayload>> first = hook.call(payload, invocationContext);
        final Future<InvocationResult<AuctionRequestPayload>> second = hook.call(payload, invocationContext);
        apiResponse.complete(HttpClientResponse.of(200, null, "{\"data\":{\"eids\":[{\"source\":\"intentiq.com\","
                + "\"uids\":[{\"id\":\"abc\"}]}]},\"abTestUuid\":\"S2S_ab\",\"tc\":0}"));

        // then
        assertThat(second.toCompletionStage()).succeedsWithin(Duration.ofSeconds(5));
        verify(httpClient, times(1)).get(any(), any(), anyLong());
        assertThat(first.result().action()).isEqualTo(InvocationAction.update);
        assertThat(second.result().action()).isEqualTo(InvocationAction.update);
        assertThat(((IntentiqIdentityModuleContext) second.result().moduleContext()).abTestUuid())
                .isEqualTo("S2S_ab");
        assertThat(counter("cache.in_flight.joined")).isEqualTo(1);
    }

    @Test
    public void callShouldCompleteOnItsOwnContextWhenJoiningResolutionInFlight() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        final Promise<HttpClientResponse> apiResponse = Promise.promise();
        when(httpClient.get(any(), any(), anyLong())).thenReturn(apiResponse.future());
        final IntentiqIdentityProcessedAuctionRequestHook hook = target(API_ENDPOINT, "123", cache);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());
        hook.call(payload, invocationContext);

        final Context joiningContext = ((VertxInternal) vertx).createEventLoopContext();
        final CompletableFuture<Void> joined = new CompletableFuture<>();
        final CompletableFuture<Context> completionContext = new CompletableFuture<>();
        joiningContext.runOnContext(ignored -> {
            hook.call(payload, invocationContext)
                    .onComplete(result -> completionContext.complete(Vertx.currentContext()));
            joined.complete(null);
        });
        assertThat(joined).succeedsWithin(Duration.ofSeconds(5));

        // when
        apiResponse.complete(HttpClientResponse.of(200, null, EIDS_BODY));

        // then
        assertThat(completionContext).succeedsWithin(Duration.ofSeconds(5)).isSameAs(joiningContext);
        assertThat(counter("cache.in_flight.joined")).isEqualTo(1);
    }

    @Test
    public void callShouldCallApiAgainOnceTheInFlightCallCompleted() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenResponse(EIDS_BODY);
        final IntentiqIdentityProcessedAuctionRequestHook hook = target(API_ENDPOINT, "123", cache);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        hook.call(payload, invocationContext).result();
        hook.call(payload, invocationContext).result();

        // then
        verify(httpClient, times(2)).get(any(), any(), anyLong());
        assertThat(counter("cache.in_flight.joined")).isZero();
    }

    @Test
    public void callShouldJoinWhileTheCacheLookupIsStillOpen() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        final Promise<CacheResult> lookup = Promise.promise();
        when(cache.get(any())).thenReturn(lookup.future());
        givenResponse(EIDS_BODY);
        final IntentiqIdentityProcessedAuctionRequestHook hook = target(API_ENDPOINT, "123", cache);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(
                BidRequest.builder().device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final Future<InvocationResult<AuctionRequestPayload>> first = hook.call(payload, invocationContext);
        final Future<InvocationResult<AuctionRequestPayload>> second = hook.call(payload, invocationContext);
        lookup.complete(CacheResult.miss());

        // then
        assertThat(second.toCompletionStage()).succeedsWithin(Duration.ofSeconds(5));
        verify(cache, times(1)).get(any());
        verify(httpClient, times(1)).get(any(), any(), anyLong());
        assertThat(first.result().action()).isEqualTo(InvocationAction.update);
        assertThat(second.result().action()).isEqualTo(InvocationAction.update);
    }

    @Test
    public void callShouldUseAnAllowedRequestPartnerIdForTheCallTheCacheScopeTheMetricsAndTheContext() {
        // given
        final IdentityCache cache = mock(IdentityCache.class);
        when(cache.get(any())).thenReturn(Future.succeededFuture(CacheResult.miss()));
        givenCapturedResponse();
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("777")
                .device(Device.builder().ifa("MAID-1").build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), cache).call(payload, invocationContext).result();

        // then
        assertThat(extractParam(urlCaptor.getValue(), "dpi")).isEqualTo("777");
        @SuppressWarnings("unchecked")
        final ArgumentCaptor<List<CacheKey>> keys = ArgumentCaptor.forClass(List.class);
        verify(cache).get(keys.capture());
        assertThat(keys.getValue()).isNotEmpty().allSatisfy(key -> assertThat(key.key()).startsWith("777:"));
        assertThat(((IntentiqIdentityModuleContext) result.moduleContext()).partnerId()).isEqualTo("777");
        assertThat(metricRegistry.counter(PREFIX + "api.success_777").getCount()).isEqualTo(1);
        assertThat(counter("api.success")).isZero();
    }

    @Test
    public void callShouldIgnoreARequestPartnerIdThatIsNotAllowedAndCountIt() {
        // given
        givenCapturedResponse();
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("999").build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(extractParam(urlCaptor.getValue(), "dpi")).isEqualTo("123");
        assertThat(((IntentiqIdentityModuleContext) result.moduleContext()).partnerId()).isEqualTo("123");
        assertThat(metricRegistry.counter(PREFIX + "partner.not_allowed").getCount()).isEqualTo(1);
    }

    @Test
    public void callShouldSkipWhenTheRequestPartnerIdIsNotAllowedAndNoneIsConfigured() {
        // given
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("999").build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist(null, List.of("777"), null).call(payload, invocationContext).result();

        // then
        verifyNoInteractions(httpClient);
        assertThat(result.action()).isEqualTo(InvocationAction.update);
        assertThat(applyUpdate(result, payload).getExt().containsProperty("intentiq")).isFalse();
    }

    @Test
    public void callShouldWorkWithOnlyARequestPartnerIdAndNoConfiguredOne() {
        // given
        givenCapturedResponse();
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("777").build());

        // when
        targetWithAllowlist(null, List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(extractParam(urlCaptor.getValue(), "dpi")).isEqualTo("777");
    }

    @Test
    public void callShouldTakeTheAllowlistFromTheAccountConfig() {
        // given
        givenCapturedResponse();
        final ObjectNode account = MAPPER.mapper().createObjectNode();
        account.putArray("allowed-partner-ids").add("888");
        when(invocationContext.accountConfig()).thenReturn(account);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("888").build());

        // when
        targetWithAllowlist("123", List.of(), null).call(payload, invocationContext).result();

        // then
        assertThat(extractParam(urlCaptor.getValue(), "dpi")).isEqualTo("888");
    }

    @Test
    public void callShouldRemoveExtIntentiqAndKeepTheRestOfTheExtWhenEnriching() {
        // given
        givenResponse(EIDS_BODY);
        final ExtRequest ext = ExtRequest.of(ExtRequestPrebid.builder().debug(1).build());
        ext.addProperty("intentiq", MAPPER.mapper().createObjectNode().put("partnerId", "777"));
        ext.addProperty("other", MAPPER.mapper().getNodeFactory().textNode("keep"));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder().ext(ext).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        final BidRequest updated = applyUpdate(result, payload);
        assertThat(updated.getExt().containsProperty("intentiq")).isFalse();
        assertThat(updated.getExt().getProperty("other").asText()).isEqualTo("keep");
        assertThat(updated.getExt().getPrebid().getDebug()).isEqualTo(1);
        assertThat(updated.getUser().getEids()).extracting(Eid::getSource).containsExactly("intentiq.com");
    }

    @Test
    public void callShouldRemoveExtIntentiqWhenThereAreNoIds() {
        // given
        givenResponse(EMPTY_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("777").build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.update);
        final BidRequest updated = applyUpdate(result, payload);
        assertThat(updated.getExt().containsProperty("intentiq")).isFalse();
        assertThat(updated.getUser()).isNull();
    }

    @Test
    public void callShouldRemoveExtIntentiqWhenTheCallFails() {
        // given
        when(httpClient.get(any(), any(), anyLong())).thenReturn(Future.failedFuture("timeout"));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("777").build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(applyUpdate(result, payload).getExt().containsProperty("intentiq")).isFalse();
        assertThat(((IntentiqIdentityModuleContext) result.moduleContext()).partnerId()).isEqualTo("777");
    }

    @Test
    public void callShouldRemoveExtIntentiqWhenSkippedForMissingConsent() {
        // given
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(requestWithPartner("777")
                .regs(Regs.builder().gdpr(1).build()).build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        verifyNoInteractions(httpClient);
        assertThat(applyUpdate(result, payload).getExt().containsProperty("intentiq")).isFalse();
    }

    @Test
    public void callShouldStayNoActionWithoutExtIntentiqAndWithoutIds() {
        // given
        givenResponse(EMPTY_BODY);
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder().build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(((IntentiqIdentityModuleContext) result.moduleContext()).partnerId()).isEqualTo("123");
    }

    @Test
    public void callShouldUseThePartnerIdTheRawAuctionRequestHookKept() {
        // given
        givenCapturedResponse();
        when(invocationContext.moduleContext()).thenReturn(new RequestPartnerContext("777"));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder().build());

        // when
        final InvocationResult<AuctionRequestPayload> result =
                targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(extractParam(urlCaptor.getValue(), "dpi")).isEqualTo("777");
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        assertThat(((IntentiqIdentityModuleContext) result.moduleContext()).partnerId()).isEqualTo("777");
    }

    @Test
    public void callShouldCheckThePartnerIdTheRawAuctionRequestHookKeptAgainstTheAllowlist() {
        // given
        givenCapturedResponse();
        when(invocationContext.moduleContext()).thenReturn(new RequestPartnerContext("999"));
        final AuctionRequestPayload payload = AuctionRequestPayloadImpl.of(BidRequest.builder().build());

        // when
        targetWithAllowlist("123", List.of("777"), null).call(payload, invocationContext).result();

        // then
        assertThat(extractParam(urlCaptor.getValue(), "dpi")).isEqualTo("123");
        assertThat(metricRegistry.counter(PREFIX + "partner.not_allowed").getCount()).isEqualTo(1);
    }

    private IntentiqIdentityProcessedAuctionRequestHook targetWithAllowlist(String partnerId,
                                                                           List<String> allowed,
                                                                           IdentityCache cache) {

        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setApiEndpoint(API_ENDPOINT);
        properties.setPartnerId(partnerId);
        properties.setAllowedPartnerIds(allowed);
        properties.setTimeout(1000L);
        if (cache != null) {
            properties.getCache().setEnabled(true);
        }
        final ConfigResolver configResolver = new ConfigResolver(MAPPER.mapper(), MERGER, properties);
        return new IntentiqIdentityProcessedAuctionRequestHook(
                configResolver,
                httpClient,
                MAPPER,
                vertx,
                cache,
                new FirstPartyKeyExtractor(10),
                metrics,
                activityControls);
    }

    private static BidRequest.BidRequestBuilder requestWithPartner(String partnerId) {
        final ExtRequest ext = ExtRequest.empty();
        ext.addProperty("intentiq", MAPPER.mapper().createObjectNode().put("partnerId", partnerId));
        return BidRequest.builder().ext(ext);
    }

    private void givenResponse(String body) {
        when(httpClient.get(any(), any(), anyLong()))
                .thenReturn(Future.succeededFuture(HttpClientResponse.of(200, null, body)));
    }

    private void givenCapturedResponse() {
        when(httpClient.get(urlCaptor.capture(), headersCaptor.capture(), anyLong()))
                .thenReturn(Future.succeededFuture(HttpClientResponse.of(200, null, EMPTY_BODY)));
    }

    private static BidRequest applyUpdate(InvocationResult<AuctionRequestPayload> result,
                                          AuctionRequestPayload payload) {

        final PayloadUpdate<AuctionRequestPayload> update = result.payloadUpdate();
        return update.apply(payload).bidRequest();
    }

    private static String extractParam(String url, String key) {
        final int start = url.indexOf("&" + key + "=") + key.length() + 2;
        final int end = url.indexOf('&', start);
        final String value = url.substring(start, end < 0 ? url.length() : end);
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
