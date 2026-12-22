package org.prebid.server.hooks.modules.intentiq.identity.v1;

import com.codahale.metrics.MetricRegistry;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Regs;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.User;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import io.vertx.core.Future;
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
import org.prebid.server.hooks.execution.v1.auction.AuctionResponsePayloadImpl;
import org.prebid.server.activity.Activity;
import org.prebid.server.activity.infrastructure.ActivityInfrastructure;
import org.prebid.server.auction.IpAddressHelper;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdActivityMask;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdTcfMask;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ActivityControls;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.model.IntentiqIdentityModuleContext;
import org.prebid.server.hooks.modules.intentiq.identity.model.RequestPartnerContext;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.IntentiqIdentityProperties;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ConfigResolver;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionResponsePayload;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.json.JsonMerger;
import org.prebid.server.json.ObjectMapperProvider;
import org.prebid.server.proto.openrtb.ext.request.ExtRequest;
import org.prebid.server.vertx.httpclient.HttpClient;
import org.prebid.server.vertx.httpclient.model.HttpClientResponse;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class IntentiqIdentityAuctionResponseHookTest {

    private static final JacksonMapper MAPPER = new JacksonMapper(ObjectMapperProvider.mapper());
    private static final JsonMerger MERGER = new JsonMerger(MAPPER);
    private static final String REPORTS = "https://reports.example.com/report";

    @Mock
    private HttpClient httpClient;

    @Mock
    private AuctionInvocationContext invocationContext;

    @Mock
    private AuctionContext auctionContext;

    @Captor
    private ArgumentCaptor<String> urlCaptor;

    private final MetricRegistry metricRegistry = new MetricRegistry();
    private final IntentiqIdentityMetrics metrics = new IntentiqIdentityMetrics(metricRegistry);
    private final ActivityControls activityControls = new ActivityControls(
            new UserFpdActivityMask(new UserFpdTcfMask(new IpAddressHelper(64, 56, List.of()))));

    @BeforeEach
    public void setUp() {
        when(invocationContext.accountConfig()).thenReturn(MAPPER.mapper().createObjectNode());
        when(invocationContext.auctionContext()).thenReturn(auctionContext);
        when(invocationContext.moduleContext()).thenReturn(null);
        when(httpClient.get(urlCaptor.capture(), any(), anyLong()))
                .thenReturn(Future.succeededFuture(HttpClientResponse.of(200, null, "{}")));
    }

    private IntentiqIdentityAuctionResponseHook target(String reportsEndpoint, String partnerId) {
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setReportsEndpoint(reportsEndpoint);
        properties.setPartnerId(partnerId);
        properties.setTimeout(1000L);
        final ConfigResolver configResolver = new ConfigResolver(MAPPER.mapper(), MERGER, properties);
        return new IntentiqIdentityAuctionResponseHook(configResolver, httpClient, MAPPER, metrics, activityControls);
    }

    @Test
    public void callShouldReportToThePartnerTheEnrichHookUsed() {
        // given
        givenRequest(BidRequest.builder().build());
        when(invocationContext.moduleContext())
                .thenReturn(new IntentiqIdentityModuleContext(System.nanoTime(), "ab-1", null, "777"));
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&dpi=777&");
        assertThat(rdataJson(urlCaptor.getValue())).contains("\"partnerId\":\"777\"");
    }

    @Test
    public void callShouldResolveTheRequestPartnerIdWhenThereIsNoModuleContext() {
        // given — the enrich hook timed out, so the request still carries ext.intentiq
        final ExtRequest ext = ExtRequest.empty();
        ext.addProperty("intentiq", MAPPER.mapper().createObjectNode().put("partnerId", "777"));
        givenRequest(BidRequest.builder().ext(ext).build());
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();
        final IntentiqIdentityAuctionResponseHook target = targetWithAllowlist(REPORTS, "999", List.of("777"));

        // when
        target.call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&dpi=777&");
    }

    @Test
    public void callShouldUseThePartnerIdTheRawAuctionRequestHookKeptWhenTheEnrichHookTimedOut() {
        // given: the enrich hook timed out, so only the early hook's context is there
        givenRequest(BidRequest.builder().build());
        when(invocationContext.moduleContext()).thenReturn(new RequestPartnerContext("777"));
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        targetWithAllowlist(REPORTS, "999", List.of("777")).call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).contains("&dpi=777&");
    }

    @Test
    public void callShouldNotReportWhenTheEnrichHookHadNoPartner() {
        // given
        givenRequest(BidRequest.builder().build());
        when(invocationContext.moduleContext())
                .thenReturn(new IntentiqIdentityModuleContext(System.nanoTime(), null, null, null));
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        target(REPORTS, null).call(payload(response("seat", bid)), invocationContext);

        // then
        verifyNoInteractions(httpClient);
    }

    private IntentiqIdentityAuctionResponseHook targetWithAllowlist(String reportsEndpoint, String partnerId,
                                                                    List<String> allowed) {

        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setReportsEndpoint(reportsEndpoint);
        properties.setPartnerId(partnerId);
        properties.setAllowedPartnerIds(allowed);
        final ConfigResolver configResolver = new ConfigResolver(MAPPER.mapper(), MERGER, properties);
        return new IntentiqIdentityAuctionResponseHook(configResolver, httpClient, MAPPER, metrics, activityControls);
    }

    private AuctionResponsePayload payload(BidResponse bidResponse) {
        return AuctionResponsePayloadImpl.of(bidResponse);
    }

    private void givenRequest(BidRequest bidRequest) {
        when(auctionContext.getBidRequest()).thenReturn(bidRequest);
    }

    private static BidResponse response(String seat, Bid... bids) {
        return BidResponse.builder()
                .cur("USD")
                .seatbid(List.of(SeatBid.builder().seat(seat).bid(List.of(bids)).build()))
                .build();
    }

    private static String rdataJson(String url) {
        final String marker = "rdata=";
        final String encoded = url.substring(url.indexOf(marker) + marker.length());
        return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
    }

    @Test
    public void callShouldReportWinningBidWithRdataAndConstants() {
        // given
        givenRequest(BidRequest.builder()
                .site(Site.builder().domain("test.com").build())
                .device(Device.builder().ip("1.2.3.4").ua("UA").build())
                .build());
        when(invocationContext.moduleContext())
                .thenReturn(new IntentiqIdentityModuleContext(System.nanoTime(), "ab-123", null, "999"));
        final Bid bid = Bid.builder().impid("imp1").price(BigDecimal.valueOf(1.18)).build();

        // when
        target(REPORTS, "999").call(payload(response("pubmatic", bid)), invocationContext);

        // then
        final String url = urlCaptor.getValue();
        assertThat(url).startsWith(REPORTS + "?at=45&rtype=1&source=pbjv&dpi=999&rdata=");
        assertThat(url).contains("pubmatic").contains("imp1").contains("ab-123").contains("test.com");
        assertThat(metricRegistry.counter("modules.module.intentiq-identity.custom.impression.reported_999")
                .getCount())
                .isEqualTo(1);
    }

    @Test
    public void callShouldReportEachWinningBid() {
        // given
        givenRequest(BidRequest.builder().build());
        final Bid bid1 = Bid.builder().impid("a").price(BigDecimal.ONE).build();
        final Bid bid2 = Bid.builder().impid("b").price(BigDecimal.TEN).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid1, bid2)), invocationContext);

        // then
        verify(httpClient, times(2)).get(any(), any(), anyLong());
    }

    @Test
    public void callShouldOmitAbTestUuidWhenAbsent() {
        // given
        givenRequest(BidRequest.builder().build());
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(urlCaptor.getValue()).doesNotContain("abTestUuid");
    }

    @Test
    public void callShouldIncludeOriginalCpmAndCurrencyFromBidExt() {
        // given
        givenRequest(BidRequest.builder().build());
        final ObjectNode ext = MAPPER.mapper().createObjectNode();
        ext.put("origbidcpm", new BigDecimal("2.50"));
        ext.put("origbidcur", "EUR");
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.valueOf(1.18)).ext(ext).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid)), invocationContext);

        // then
        final String rdata = rdataJson(urlCaptor.getValue());
        assertThat(rdata).contains("\"originalCpm\":2.50").contains("\"originalCurrency\":\"EUR\"");
    }

    @Test
    public void callShouldIncludePartnerAuctionIdFromRequestId() {
        // given
        givenRequest(BidRequest.builder().id("auction-77").build());
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(rdataJson(urlCaptor.getValue())).contains("\"partnerAuctionId\":\"auction-77\"");
    }

    @Test
    public void callShouldIncludeTerminationCauseFromModuleContext() {
        // given
        givenRequest(BidRequest.builder().build());
        when(invocationContext.moduleContext())
                .thenReturn(new IntentiqIdentityModuleContext(System.nanoTime(), "ab-1", 7L, "999"));
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(rdataJson(urlCaptor.getValue())).contains("\"terminationCause\":7");
    }

    @Test
    public void callShouldOmitTerminationCauseWhenModuleContextHasNone() {
        // given
        givenRequest(BidRequest.builder().build());
        when(invocationContext.moduleContext())
                .thenReturn(new IntentiqIdentityModuleContext(System.nanoTime(), "ab-1", null, "999"));
        final Bid bid = Bid.builder().impid("a").price(BigDecimal.ONE).build();

        // when
        target(REPORTS, "999").call(payload(response("seat", bid)), invocationContext);

        // then
        assertThat(rdataJson(urlCaptor.getValue())).doesNotContain("terminationCause");
    }

    @Test
    public void callShouldReportOnlyHighestBidPerImpressionAcrossSeats() {
        // given — two bidders bid on imp "a", one on imp "b"
        givenRequest(BidRequest.builder().build());
        final BidResponse bidResponse = BidResponse.builder()
                .cur("USD")
                .seatbid(List.of(
                        SeatBid.builder().seat("low").bid(List.of(
                                Bid.builder().impid("a").price(BigDecimal.ONE).build(),
                                Bid.builder().impid("b").price(BigDecimal.valueOf(3)).build())).build(),
                        SeatBid.builder().seat("high").bid(List.of(
                                Bid.builder().impid("a").price(BigDecimal.TEN).build())).build()))
                .build();

        // when
        target(REPORTS, "999").call(payload(bidResponse), invocationContext);

        // then — one report per impression: imp a by the higher bidder, imp b by its only bidder
        verify(httpClient, times(2)).get(any(), any(), anyLong());
        assertThat(urlCaptor.getAllValues()).extracting(IntentiqIdentityAuctionResponseHookTest::rdataJson)
                .anySatisfy(rdata -> assertThat(rdata).contains("\"bidderCode\":\"high\"")
                        .contains("\"placementId\":\"a\""))
                .anySatisfy(rdata -> assertThat(rdata).contains("\"bidderCode\":\"low\"")
                        .contains("\"placementId\":\"b\""))
                .noneSatisfy(rdata -> assertThat(rdata).contains("\"bidderCode\":\"low\"")
                        .contains("\"placementId\":\"a\""));
    }

    @Test
    public void callShouldUseReportsTimeoutRatherThanEnrichmentTimeout() {
        // given
        givenRequest(BidRequest.builder().build());
        final IntentiqIdentityProperties properties = new IntentiqIdentityProperties();
        properties.setReportsEndpoint(REPORTS);
        properties.setPartnerId("999");
        properties.setTimeout(80L);
        properties.setReportsTimeout(1500L);
        final IntentiqIdentityAuctionResponseHook hook = new IntentiqIdentityAuctionResponseHook(
                new ConfigResolver(MAPPER.mapper(), MERGER, properties), httpClient, MAPPER, metrics, activityControls);

        // when
        hook.call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE).build())),
                invocationContext);

        // then
        verify(httpClient).get(any(), any(), eq(1500L));
    }

    @Test
    public void callShouldCountNon2xxReportAsError() {
        // given
        givenRequest(BidRequest.builder().build());
        when(httpClient.get(any(), any(), anyLong()))
                .thenReturn(Future.succeededFuture(HttpClientResponse.of(500, null, "")));

        // when
        target(REPORTS, "999").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        assertThat(metricRegistry.counter("modules.module.intentiq-identity.custom.impression.error_999")
                .getCount()).isEqualTo(1);
        assertThat(metricRegistry.counter("modules.module.intentiq-identity.custom.impression.reported_999")
                .getCount()).isZero();
    }

    @Test
    public void callShouldNotReportWhenGdprAppliesWithoutConsent() {
        // given
        givenRequest(BidRequest.builder()
                .regs(Regs.builder().gdpr(1).build())
                .device(Device.builder().ip("1.2.3.4").ua("UA").build())
                .build());

        // when
        target(REPORTS, "999").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldNotReportWhenCoppaApplies() {
        // given
        givenRequest(BidRequest.builder()
                .regs(Regs.builder().coppa(1).build())
                .device(Device.builder().ip("1.2.3.4").ua("UA").build())
                .build());

        // when
        target(REPORTS, "999").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldNotReportWhenReportAnalyticsIsNotAllowed() {
        // given
        givenRequest(BidRequest.builder().device(Device.builder().ip("1.2.3.4").ua("UA").build()).build());
        givenDisallowedActivities(Activity.REPORT_ANALYTICS);

        // when
        target(REPORTS, "999").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        verifyNoInteractions(httpClient);
        assertThat(metricRegistry.counter("modules.module.intentiq-identity.custom.skip.activity_999").getCount())
                .isEqualTo(1);
    }

    @Test
    public void callShouldReportMaskedIpWhenTransmitPreciseGeoIsNotAllowed() {
        // given
        givenRequest(BidRequest.builder().device(Device.builder().ip("1.2.3.4").ua("UA").build()).build());
        givenDisallowedActivities(Activity.TRANSMIT_GEO);

        // when
        target(REPORTS, "999").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        final String url = URLDecoder.decode(urlCaptor.getValue(), StandardCharsets.UTF_8);
        assertThat(url).contains("1.2.3.0").doesNotContain("1.2.3.4");
    }

    private void givenDisallowedActivities(Activity... disallowed) {
        final ActivityInfrastructure activityInfrastructure = mock(ActivityInfrastructure.class);
        final Set<Activity> disallowedSet = Set.of(disallowed);
        when(activityInfrastructure.isAllowed(any(), any()))
                .thenAnswer(invocation -> !disallowedSet.contains(invocation.<Activity>getArgument(0)));
        when(auctionContext.getActivityInfrastructure()).thenReturn(activityInfrastructure);
    }

    @Test
    public void callShouldReportWhenGdprAppliesWithConsent() {
        // given
        givenRequest(BidRequest.builder()
                .regs(Regs.builder().gdpr(1).build())
                .user(User.builder().consent("TCF").build())
                .build());

        // when
        target(REPORTS, "999").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        verify(httpClient).get(any(), any(), anyLong());
    }

    @Test
    public void callShouldNotReportWithoutPartnerId() {
        // given
        givenRequest(BidRequest.builder().build());

        // when
        target(REPORTS, "").call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE)
                .build())), invocationContext);

        // then
        verifyNoInteractions(httpClient);
    }

    @Test
    public void callShouldReturnNoActionAndSkipReportingWhenReportsEndpointBlank() {
        // when
        final var result = target(null, "999")
                .call(payload(response("seat", Bid.builder().impid("a").price(BigDecimal.ONE).build())),
                        invocationContext)
                .result();

        // then
        assertThat(result.action()).isEqualTo(InvocationAction.no_action);
        verifyNoInteractions(httpClient);
    }
}
