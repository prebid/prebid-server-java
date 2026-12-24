package org.prebid.server.bidder.seedtag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.Source;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import io.vertx.core.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.VertxTest;
import org.prebid.server.bidder.model.BidderBid;
import org.prebid.server.bidder.model.BidderCall;
import org.prebid.server.bidder.model.BidderError;
import org.prebid.server.bidder.model.HttpRequest;
import org.prebid.server.bidder.model.HttpResponse;
import org.prebid.server.bidder.model.Result;
import org.prebid.server.currency.CurrencyConversionService;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.proto.openrtb.ext.request.seedtag.ExtImpSeedtag;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static java.util.Arrays.asList;
import static java.util.Collections.singletonList;
import static java.util.function.UnaryOperator.identity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.prebid.server.proto.openrtb.ext.response.BidType.banner;
import static org.prebid.server.proto.openrtb.ext.response.BidType.video;

@ExtendWith(MockitoExtension.class)
public class SeedtagBidderTest extends VertxTest {

    public static final String ENDPOINT_URL = "https://test.endpoint.com";
    private static final String TIMEOUT_NOTIFICATION_URL = "https://s.seedtag.com/se/hb/timeout";

    @Mock
    private CurrencyConversionService currencyConversionService;

    private SeedtagBidder target;

    @BeforeEach
    public void setUp() {
        target = new SeedtagBidder(
                ENDPOINT_URL, TIMEOUT_NOTIFICATION_URL, currencyConversionService, jacksonMapper);
    }

    @Test
    public void creationShouldFailOnInvalidEndpointUrl() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SeedtagBidder(
                        "invalid_url",
                        TIMEOUT_NOTIFICATION_URL,
                        currencyConversionService,
                        jacksonMapper));
    }

    @Test
    public void creationShouldFailOnInvalidTimeoutNotificationUrl() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SeedtagBidder(
                        ENDPOINT_URL,
                        "invalid_url",
                        currencyConversionService,
                        jacksonMapper));
    }

    @Test
    public void makeHttpRequestsShouldMakeOneRequestWithAllImps() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(asList(
                        givenImp(identity()),
                        givenImp(identity()))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        final BidRequest outgoingRequest = result.getValue().getFirst().getPayload();
        assertThat(outgoingRequest.getImp()).hasSize(2);
        assertThat(outgoingRequest.getCur()).containsExactly("USD");
    }

    @Test
    public void makeHttpRequestsShouldConvertCurrency() {
        // given
        given(currencyConversionService.convertCurrency(any(), any(), anyString(), anyString()))
                .willReturn(BigDecimal.TEN);

        final BidRequest bidRequest = givenBidRequest(imp -> imp
                .bidfloor(BigDecimal.TWO)
                .bidfloorcur("EUR"));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .flatExtracting(BidRequest::getImp)
                .extracting(Imp::getBidfloor, Imp::getBidfloorcur)
                .containsExactly(tuple(BigDecimal.TEN, "USD"));
    }

    @Test
    public void makeHttpRequestsShouldSkipImpsWithCurrencyThatCanNotBeConverted() {
        // given
        given(currencyConversionService.convertCurrency(any(), any(), anyString(), anyString()))
                .willThrow(PreBidException.class);

        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(asList(
                        givenImp(identity()),
                        givenImp(impBuilder -> impBuilder
                                .bidfloor(BigDecimal.TEN)
                                .bidfloorcur("EUR")))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).hasSize(1);
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .flatExtracting(BidRequest::getImp)
                .hasSize(1);
    }

    @Test
    public void makeHttpRequestsShouldSucceedWithPublisherIdAndRonIdIntegrationType() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(singletonList(
                        givenImp(ExtImpSeedtag.of(null, "somePubId", "ronId")))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1);
        assertThat(result.getValue().getFirst().getPayload().getImp()).hasSize(1);
    }

    @Test
    public void makeHttpRequestsShouldSucceedWithAdUnitIdAndPublisherIdWhenIntegrationTypeIsRonId() {
        // given: adUnitId is irrelevant when integrationType is ronId — publisherId is what matters
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(singletonList(
                        givenImp(ExtImpSeedtag.of("someAdUnitId", "somePubId", "ronId")))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1);
    }

    @Test
    public void makeHttpRequestsShouldSucceedWithAdUnitIdWhenIntegrationTypeIsAbsent() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(singletonList(
                        givenImp(ExtImpSeedtag.of("someAdUnitId", null, null)))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1);
    }

    @Test
    public void makeHttpRequestsShouldSkipImpWithRonIdIntegrationTypeButMissingPublisherId() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(singletonList(
                        givenImp(ExtImpSeedtag.of("someAdUnitId", null, "ronId")))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).isEmpty();
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).contains("publisherId is required when integrationType is 'ronId'");
                });
    }

    @Test
    public void makeHttpRequestsShouldSkipImpWithNoAdUnitIdAndNoRonIdIntegrationType() {
        // given: no adUnitId and integrationType is not ronId → adUnitId is required
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(singletonList(
                        givenImp(ExtImpSeedtag.of(null, "somePubId", null)))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).isEmpty();
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).contains("adUnitId is required when integrationType is not 'ronId'");
                });
    }

    @Test
    public void makeHttpRequestsShouldSkipImpWithNoAdUnitIdAndNoParams() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                identity(),
                requestBuilder -> requestBuilder.imp(singletonList(
                        givenImp(ExtImpSeedtag.of(null, null, null)))));

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).isEmpty();
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).contains("adUnitId is required when integrationType is not 'ronId'");
                });
    }

    @Test
    public void makeBidsShouldReturnEmptyListIfBidResponseIsNull() throws JsonProcessingException {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall(mapper.writeValueAsString(null));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnEmptyListIfBidResponseSeatBidIsNull() throws JsonProcessingException {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall(BidResponse.builder().build());

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfResponseBodyCouldNotBeParsed() {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall("invalid");

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("Failed to decode: Unrecognized token");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnBannerBidIfMediaTypeBanner() throws JsonProcessingException {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall(
                givenBidResponse(bidBuilder -> bidBuilder.impid("123").mtype(1)));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .containsExactly(BidderBid.of(Bid.builder().impid("123").mtype(1).build(), banner, "USD"));
    }

    @Test
    public void makeBidsShouldReturnVideoBidIfMediaTypeVideo() throws JsonProcessingException {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall(
                givenBidResponse(bidBuilder -> bidBuilder.impid("123").mtype(2)));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .containsExactly(BidderBid.of(Bid.builder().impid("123").mtype(2).build(), video, "USD"));
    }

    @Test
    public void makeBidsShouldReturnErrorIfMediaTypeInvalid() throws JsonProcessingException {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall(
                givenBidResponse(bidBuilder -> bidBuilder.impid("123").mtype(4).id("456")));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("Invalid bid.mtype for bid.id: '456'");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeTimeoutNotificationShouldUseSourceTidAndBundleForAppRequest() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .tmax(322L)
                .source(Source.builder().tid("7dd3945e-08e8-4daf-975a-55eae32ee248").build())
                .app(App.builder().bundle("com.iphonedroid.marca").build())
                .imp(singletonList(givenImp(ExtImpSeedtag.of(null, "5a0998f2f2c89807005d53c3", "ronId"))))
                .build();

        // when
        final HttpRequest<Void> notification = target.makeTimeoutNotification(givenHttpRequest(bidRequest));

        // then
        assertTimeoutNotification(notification, Map.of(
                "source", "PrebidServer",
                "publisherToken", "5a0998f2f2c89807005d53c3",
                "bundle", "com.iphonedroid.marca",
                "tid", "7dd3945e-08e8-4daf-975a-55eae32ee248",
                "timeout", "322"));
    }

    @Test
    public void makeTimeoutNotificationShouldSendDomainAndNotBundleForSiteRequest() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .tmax(750L)
                .source(Source.builder().tid("auction-tid").build())
                .site(Site.builder().domain("example.com").page("https://example.com/article").build())
                .imp(singletonList(givenImp(ExtImpSeedtag.of(null, "pub-1", "ronId"))))
                .build();

        // when
        final HttpRequest<Void> notification = target.makeTimeoutNotification(givenHttpRequest(bidRequest));

        // then
        assertTimeoutNotification(notification, Map.of(
                "source", "PrebidServer",
                "publisherToken", "pub-1",
                "domain", "example.com",
                "tid", "auction-tid",
                "timeout", "750"));
    }

    @Test
    public void makeTimeoutNotificationShouldOmitTidWhenSourceTidIsMissing() {
        // given
        final ObjectNode ext = mapper.createObjectNode();
        ext.put("tid", "only-imp-tid");
        ext.set("bidder", mapper.valueToTree(ExtImpSeedtag.of(null, "pub-1", "ronId")));

        final BidRequest bidRequest = BidRequest.builder()
                .tmax(500L)
                .app(App.builder().bundle("com.example.app").build())
                .imp(singletonList(Imp.builder().id("imp-1").ext(ext).build()))
                .build();

        // when
        final HttpRequest<Void> notification = target.makeTimeoutNotification(givenHttpRequest(bidRequest));

        // then
        assertTimeoutNotification(notification, Map.of(
                "source", "PrebidServer",
                "publisherToken", "pub-1",
                "bundle", "com.example.app",
                "timeout", "500"));
    }

    @Test
    public void makeTimeoutNotificationShouldUseTheFirstPublisherIdAndAdUnitId() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .tmax(500L)
                .source(Source.builder().tid("auction-tid").build())
                .app(App.builder().bundle("com.example.app").build())
                .imp(asList(
                        givenImp(ExtImpSeedtag.of("first-unit", "first-pub", "ronId")),
                        givenImp(ExtImpSeedtag.of("second-unit", "second-pub", "ronId"))))
                .build();

        // when
        final HttpRequest<Void> notification = target.makeTimeoutNotification(givenHttpRequest(bidRequest));

        // then
        assertTimeoutNotification(notification, Map.of(
                "source", "PrebidServer",
                "publisherToken", "first-pub",
                "adUnitId", "first-unit",
                "bundle", "com.example.app",
                "tid", "auction-tid",
                "timeout", "500"));
    }

    @Test
    public void makeTimeoutNotificationShouldForwardAdUnitId() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .tmax(500L)
                .site(Site.builder().domain("example.com").build())
                .imp(singletonList(givenImp(ExtImpSeedtag.of("unit-9", "pub-1", null))))
                .build();

        // when
        final HttpRequest<Void> notification = target.makeTimeoutNotification(givenHttpRequest(bidRequest));

        // then
        assertTimeoutNotification(notification, Map.of(
                "source", "PrebidServer",
                "publisherToken", "pub-1",
                "domain", "example.com",
                "adUnitId", "unit-9",
                "timeout", "500"));
    }

    @Test
    public void makeTimeoutNotificationShouldNotifyWhenPublisherIdIsMissing() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .tmax(500L)
                .app(App.builder().bundle("com.example.app").build())
                .imp(singletonList(givenImp(ExtImpSeedtag.of("unit-9", null, null))))
                .build();

        // when
        final HttpRequest<Void> notification = target.makeTimeoutNotification(givenHttpRequest(bidRequest));

        // then
        assertTimeoutNotification(notification, Map.of(
                "source", "PrebidServer",
                "bundle", "com.example.app",
                "adUnitId", "unit-9",
                "timeout", "500"));
    }

    @Test
    public void makeTimeoutNotificationShouldReturnNullWhenRequestIsMissing() {
        assertThat(target.makeTimeoutNotification(null)).isNull();
        assertThat(target.makeTimeoutNotification(HttpRequest.<BidRequest>builder().build())).isNull();
    }

    private static void assertTimeoutNotification(HttpRequest<Void> notification, Map<String, String> query) {
        assertThat(notification.getMethod()).isEqualTo(HttpMethod.GET);
        assertThat(notification.getBody()).isEmpty();

        final URI uri = URI.create(notification.getUri());
        assertThat(uri.getScheme()).isEqualTo("https");
        assertThat(uri.getHost()).isEqualTo("s.seedtag.com");
        assertThat(uri.getPath()).isEqualTo("/se/hb/timeout");
        assertThat(queryParams(uri)).containsExactlyInAnyOrderEntriesOf(query);
    }

    private static Map<String, String> queryParams(URI uri) {
        final String query = uri.getRawQuery();
        if (query == null) {
            return Map.of();
        }

        return Arrays.stream(query.split("&"))
                .map(param -> param.split("=", 2))
                .collect(Collectors.toMap(
                        parts -> URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                        parts -> parts.length > 1
                                ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8)
                                : ""));
    }

    private static HttpRequest<BidRequest> givenHttpRequest(BidRequest bidRequest) {
        return HttpRequest.<BidRequest>builder()
                .payload(bidRequest)
                .build();
    }

    private static BidRequest givenBidRequest(
            UnaryOperator<Imp.ImpBuilder> impCustomizer,
            UnaryOperator<BidRequest.BidRequestBuilder> requestCustomizer) {
        return requestCustomizer.apply(BidRequest.builder()
                        .imp(singletonList(givenImp(impCustomizer))))
                .build();
    }

    private static BidRequest givenBidRequest(UnaryOperator<Imp.ImpBuilder> impCustomizer) {
        return givenBidRequest(impCustomizer, identity());
    }

    private static Imp givenImp(UnaryOperator<Imp.ImpBuilder> impCustomizer) {
        final ObjectNode bidderExt = mapper.createObjectNode();
        bidderExt.set("bidder", mapper.valueToTree(ExtImpSeedtag.of("someAdUnitId", null, null)));
        return impCustomizer.apply(Imp.builder().id("123").ext(bidderExt)).build();
    }

    private static Imp givenImp(ExtImpSeedtag extImpSeedtag) {
        final ObjectNode bidderExt = mapper.createObjectNode();
        bidderExt.set("bidder", mapper.valueToTree(extImpSeedtag));
        return Imp.builder().id("123").ext(bidderExt).build();
    }

    private static BidResponse givenBidResponse(UnaryOperator<Bid.BidBuilder> bidCustomizer) {
        return BidResponse.builder()
                .cur("USD")
                .seatbid(singletonList(SeatBid.builder()
                        .bid(singletonList(bidCustomizer.apply(Bid.builder()).build()))
                        .build()))
                .build();
    }

    private static BidderCall<BidRequest> givenHttpCall(String responseBody) {
        return BidderCall.succeededHttp(null, HttpResponse.of(200, null, responseBody), null);
    }

    private static BidderCall<BidRequest> givenHttpCall(BidResponse bidResponse) throws JsonProcessingException {
        return BidderCall.succeededHttp(
                null,
                HttpResponse.of(200, null, mapper.writeValueAsString(bidResponse)),
                null);
    }
}
