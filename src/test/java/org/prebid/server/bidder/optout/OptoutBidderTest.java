package org.prebid.server.bidder.optout;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.Banner;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Regs;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.User;
import com.iab.openrtb.request.Video;
import com.iab.openrtb.response.Bid;
import com.iabtcf.encoder.TCStringEncoder;
import lombok.SneakyThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.prebid.server.VertxTest;
import org.prebid.server.bidder.model.BidderBid;
import org.prebid.server.bidder.model.BidderCall;
import org.prebid.server.bidder.model.BidderError;
import org.prebid.server.bidder.model.HttpRequest;
import org.prebid.server.bidder.model.HttpResponse;
import org.prebid.server.bidder.model.Result;
import org.prebid.server.bidder.optout.model.CurrencySettings;
import org.prebid.server.bidder.optout.model.Meta;
import org.prebid.server.bidder.optout.model.OptoutBid;
import org.prebid.server.bidder.optout.model.OptoutRequest;
import org.prebid.server.bidder.optout.model.OptoutResponse;
import org.prebid.server.bidder.optout.model.OptoutSlot;
import org.prebid.server.bidder.optout.model.Viewer;
import org.prebid.server.bidder.viant.ViantBidder;
import org.prebid.server.privacy.gdpr.vendorlist.proto.PurposeCode;
import org.prebid.server.proto.openrtb.ext.ExtPrebid;
import org.prebid.server.proto.openrtb.ext.request.ExtUser;
import org.prebid.server.proto.openrtb.ext.request.optout.ExtImpOptout;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static java.util.function.UnaryOperator.identity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

public class OptoutBidderTest extends VertxTest {

    private static final String ENDPOINT_URL = "https://test.endpoint.com";
    private static final int OPTOUT_VENDOR_ID = 227;
    private static final int NOT_OPTOUT_VENDOR_ID = 123;
    private static final String DEFAULT_BID_CURRENCY = "EUR";

    private OptoutBidder target;

    @BeforeEach
    public void setUp() {
        target = new OptoutBidder(ENDPOINT_URL, jacksonMapper);
    }

    @Test
    public void creationShouldFailOnInvalidEndpointUrl() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ViantBidder("invalid_url", jacksonMapper));
    }

    @Test
    public void makeHttpRequestsShouldReturnErrorWhenImpExtCouldNotBeParsed() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                givenImp(imp -> imp.ext(mapper.valueToTree(ExtPrebid.of(null, mapper.createArrayNode())))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).isEmpty();
        assertThat(result.getErrors())
                .hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).startsWith("invalid impression extension:");
                });
    }

    @Test
    public void makeHttpRequestsShouldAddErrorsOnInvalidImps() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                givenImp(imp -> imp.ext(givenImpExt("", null))),
                givenImp(identity()),
                givenImp(imp -> imp.ext(givenImpExt(null, null))),
                givenImp(imp -> imp.ext(givenImpExt("", null))),
                givenImp(imp -> imp.ext(givenImpExt("publisherId", null))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .flatExtracting(OptoutRequest::getSlots)
                .hasSize(2);
        assertThat(result.getErrors())
                .hasSize(3)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).startsWith("optout: imp imp-1 has publisher");
                });
    }

    @Test
    public void makeHttpRequestsShouldReturnErrorWhenNotBannerImp() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                givenImp(imp -> imp
                        .id("imp-1")
                        .banner(null)
                        .video(Video.builder().build())
                        .ext(givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).isEmpty();
        assertThat(result.getErrors())
                .hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).isEqualTo("optout: imp imp-1 is not banner");
                });
    }

    @Test
    public void makeHttpRequestsShouldReturnExtImpData() {
        // given
        final ObjectNode customs = mapper.createObjectNode().put("custom1", "customValue")
                .set("custom2", mapper.createArrayNode().add("customListValue").add(227));

        final BidRequest bidRequest = givenBidRequest(
                givenImp(imp -> imp.ext(
                        givenImpExt(ExtImpOptout.of("publisher", "adslot", customs, true)))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();

        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getPublisher)
                .containsExactly("publisher");
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getOrtb2)
                .doesNotContainNull();
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .flatExtracting(OptoutRequest::getSlots)
                .extracting(OptoutSlot::getCustoms)
                .containsExactly(Map.of("custom1", "customValue", "custom2", "customListValue,227"));

        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .flatExtracting(OptoutRequest::getSlots)
                .extracting(OptoutSlot::getAdSlot)
                .containsExactly("adslot");
    }

    @Test
    public void makeHttpRequestsShouldReturnOS() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request.device(Device.builder()
                        .os("ios")
                        .build()),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getOs)
                .containsExactly("ios");
    }

    @Test
    public void makeHttpRequestsShouldReturnGdpr() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request.regs(Regs.builder().gdpr(0).build()),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getGdpr)
                .containsExactly(0);
    }

    @Test
    public void makeHttpRequestsShouldReturnDefaultValueForGdprIfGdprIsNull() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request.regs(Regs.builder().gdpr(null).build()),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getGdpr)
                .containsExactly(1);
    }

    @Test
    public void makeHttpRequestsShouldReturnViewerIfGdprAllowsForwardPersonalData() {
        // given
        final User user = givenUser("buyeruid-1", NOT_OPTOUT_VENDOR_ID);
        final BidRequest bidRequest = givenBidRequest(
                request -> request
                        .regs(Regs.builder().gdpr(0).build())
                        .user(user),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getViewer)
                .containsExactly(Viewer.of(user.getBuyeruid(), "PREBID"));
    }

    @Test
    public void makeHttpRequestsShouldReturnViewerIfConsentAllowsForwardPersonalData() {
        // given
        final User user = givenUser("buyeruid-2", OPTOUT_VENDOR_ID);
        final BidRequest bidRequest = givenBidRequest(
                request -> request
                        .regs(Regs.builder().gdpr(1).build())
                        .user(user),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getViewer)
                .containsExactly(Viewer.of(user.getBuyeruid(), "PREBID"));
    }

    @Test
    public void makeHttpRequestsShouldNotReturnViewerIfGdprAndConsentNotAllowsForwardPersonalData() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request
                        .regs(Regs.builder().gdpr(1).build())
                        .user(givenUser("buyeruid-3", NOT_OPTOUT_VENDOR_ID)),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getViewer)
                .containsOnlyNulls();
    }

    @Test
    public void makeHttpRequestsShouldMaskOrtb2RequestIfGdprAndConsentNotAllowsForwardPersonalData() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request.device(Device.builder()
                                .ip("127.0.0.1")
                                .ipv6("0000:0000:0000:0000:0000:0000:0000:0001")
                                .os("ios")
                                .build())
                        .regs(Regs.builder().gdpr(1).build())
                        .user(givenUser("buyeruid-4", NOT_OPTOUT_VENDOR_ID)),
                givenImp(imp -> imp.ext(
                        givenImpExt(ExtImpOptout.of("publisher", "adslot", null, true)))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        final ExtUser expectedUserExtFromOrtb2 = ExtUser.builder().build();
        expectedUserExtFromOrtb2.addProperty("optout", mapper.createObjectNode().put("redacted", true));

        assertThat(result.getErrors()).isEmpty();

        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getOrtb2)
                .extracting(inputRequest -> mapper.readValue(inputRequest, BidRequest.class))
                .extracting(BidRequest::getDevice)
                .containsExactly(Device.builder().os("ios").build());

        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getOrtb2)
                .extracting(inputRequest -> mapper.readValue(inputRequest, BidRequest.class))
                .extracting(BidRequest::getUser)
                .containsExactly(User.builder().ext(expectedUserExtFromOrtb2).build());
    }

    @Test
    public void makeHttpRequestsShouldReturnCurrencySettings() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request.cur(Collections.singletonList("JPY")),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getCur)
                .containsExactly(CurrencySettings.of("JPY", 1));
    }

    @Test
    public void makeHttpRequestsShouldReturnDefaultCurrencySettingsIfRequestCurrencyIsEmpty() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request.cur(Collections.emptyList()),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(HttpRequest::getPayload)
                .extracting(OptoutRequest::getCur)
                .containsExactly(CurrencySettings.of(DEFAULT_BID_CURRENCY, 1));
    }

    @Test
    public void makeHttpRequestsShouldReturnHeaders() {
        // given
        final BidRequest bidRequest = givenBidRequest(
                request -> request
                        .device(Device.builder().ua("userAgent").ip("127.0.0.1").build())
                        .regs(Regs.builder().gdpr(0).build()),
                givenImp(imp -> imp.ext(
                        givenImpExt("publisher", "adslot"))));

        // when
        final Result<List<HttpRequest<OptoutRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).hasSize(1);
        assertThat(result.getErrors()).isEmpty();

        assertThat(result.getValue())
                .extracting(HttpRequest::getHeaders)
                .extracting(map -> map.get("Content-Type"))
                .containsOnly("application/json;charset=utf-8");

        assertThat(result.getValue())
                .extracting(HttpRequest::getHeaders)
                .extracting(map -> map.get("X-Device-User-Agent"))
                .containsOnly("userAgent");

        assertThat(result.getValue())
                .extracting(HttpRequest::getHeaders)
                .extracting(map -> map.get("X-Forwarded-For"))
                .containsOnly("127.0.0.1");
    }

    @Test
    public void makeBidsShouldReturnFromAllSeatBid() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")),
                givenSlot(slot -> slot.id("456")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(
                        givenOptoutBid(builder -> builder.requestId("123").bidId("bid-1")),
                        givenOptoutBid(builder -> builder.requestId("456").bidId("bid-2"))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(BidderBid::getBid)
                .extracting(Bid::getId)
                .containsExactly("bid-1", "bid-2");
    }

    @Test
    public void makeBidsShouldReturnErrorForUnknownImpressionID() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("789")),
                givenSlot(slot -> slot.id("456")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(
                        givenOptoutBid(builder -> builder.requestId("123").bidId("bid-1")),
                        givenOptoutBid(builder -> builder.requestId("456").bidId("bid-2"))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: unknown impression ID");
                });
        assertThat(result.getValue())
                .extracting(BidderBid::getBid)
                .extracting(Bid::getId)
                .containsOnly("bid-2");
    }

    @Test
    public void makeBidsShouldParseOptoutBidsAsList() throws JsonProcessingException {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")),
                givenSlot(slot -> slot.id("456")));
        final String optoutBidsListResponse = mapper.writeValueAsString(List.of(
                givenOptoutBid(builder -> builder.requestId("123").bidId("bid-1")),
                givenOptoutBid(builder -> builder.requestId("456").bidId("bid-2"))));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(bidRequest, optoutBidsListResponse);

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(BidderBid::getBid)
                .extracting(Bid::getId)
                .containsExactly("bid-1", "bid-2");
    }

    @Test
    public void makeBidsShouldReturnErrorIfOptoutResponseIsInvalid() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(givenSlot(slot -> slot.id("123")));
        final String optoutBidsListResponse = "invalid_response";
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(bidRequest, optoutBidsListResponse);

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("invalid response: invalid_response");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfBidCurrencyIsBlank() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(
                        givenOptoutBid(builder -> builder.requestId("123").bidId("bid-1").currency(""))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: invalid bid for impression");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfBidAdIsBlank() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("EUR")
                        .ad(""))));
        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: invalid bid for impression");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfBidWidthLessThanZero() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("EUR")
                        .ad("ad")
                        .width(-100))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: invalid bid for impression");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfBidHeightLessThanZero() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("EUR")
                        .ad("ad")
                        .width(100)
                        .height(-100))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: invalid bid for impression");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfBidCpmLessThanZero() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("EUR")
                        .ad("ad")
                        .width(100)
                        .height(100)
                        .cpm(BigDecimal.valueOf(-2.3)))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: invalid bid for impression");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorIfBidIdIsBlank() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder.requestId("123").bidId(null))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: missing bid ID for impression");
                });
        assertThat(result.getValue()).isEmpty();
    }

    @Test
    public void makeBidsShouldReturnErrorForMixedResponseCurrencies() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")),
                givenSlot(slot -> slot.id("456")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(
                        givenOptoutBid(builder -> builder.requestId("123").bidId("bid-1").currency("JPY")),
                        givenOptoutBid(builder -> builder.requestId("456").bidId("bid-2").currency("USD"))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_server_response);
                    assertThat(error.getMessage()).startsWith("optout: mixed response currencies");
                });
        assertThat(result.getValue()).hasSize(1);
    }

    @Test
    public void makeBidsShouldUseDefaultTllIfBidTtlIsNull() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("EUR")
                        .ad("ad")
                        .width(100)
                        .height(100)
                        .cpm(BigDecimal.valueOf(2.3)))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(BidderBid::getBid)
                .extracting(Bid::getExp)
                .containsOnly(300);
    }

    @Test
    public void makeBidsShouldCreateValidBidderBid() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("EUR")
                        .ad("ad")
                        .width(100)
                        .height(200)
                        .cpm(BigDecimal.valueOf(2.3))
                        .creativeId("789")
                        .ttl(567))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(BidderBid::getBid)
                .containsExactly(Bid.builder().id("bid-1").impid("123").price(BigDecimal.valueOf(2.3))
                        .adm("ad").w(100).h(200).crid("789").exp(567).build());
    }

    @Test
    public void makeBidsShouldReturnADomain() {
        // given
        final OptoutRequest bidRequest = givenOptoutRequest(
                givenSlot(slot -> slot.id("123")));
        final BidderCall<OptoutRequest> httpCall = givenHttpCall(
                bidRequest,
                givenOptoutResponse(givenOptoutBid(builder -> builder
                        .requestId("123")
                        .bidId("bid-1")
                        .currency("JPY")
                        .meta(Meta.of(List.of("aDomain1", "aDomain2"))))));

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue()).hasSize(1)
                .extracting(BidderBid::getBid)
                .flatExtracting(Bid::getAdomain)
                .containsExactly("aDomain1", "aDomain2");
    }

    private static BidRequest givenBidRequest(UnaryOperator<BidRequest.BidRequestBuilder> requestCustomizer,
                                              Imp... imps) {
        return requestCustomizer.apply(BidRequest.builder()
                        .cur(List.of("USD"))
                        .site(Site.builder()
                                .page("https://example.test/story")
                                .build())
                        .app(App.builder().build())
                        .user(User.builder().ext(ExtUser.builder()
                                .data(mapper.createObjectNode())
                                .build()).build())
                        .imp(List.of(imps)))
                .build();
    }

    private static BidRequest givenBidRequest(Imp... imps) {
        return givenBidRequest(identity(), imps);
    }

    private static Imp givenImp(UnaryOperator<Imp.ImpBuilder> impCustomizer) {
        return impCustomizer.apply(Imp.builder()
                        .id("imp-1")
                        .banner(Banner.builder().w(100).h(200).build())
                        .ext(givenImpExt(ExtImpOptout.of("placementId", "placementId", null, false))))
                .build();
    }

    private static ObjectNode givenImpExt(String publisher, String adSlot) {
        return givenImpExt(ExtImpOptout.of(publisher, adSlot, null, false));
    }

    private static ObjectNode givenImpExt(ExtImpOptout extImpOptout) {
        return mapper.valueToTree(ExtPrebid.of(null, extImpOptout));
    }

    private static User givenUser(String buyeruid, int vendorConsent) {
        return User.builder()
                .buyeruid(buyeruid)
                .consent(TCStringEncoder.newBuilder()
                        .version(2)
                        .addPurposesConsent(PurposeCode.TWO.code())
                        .addVendorConsent(vendorConsent)
                        .encode())
                .ext(ExtUser.builder()
                        .data(mapper.createObjectNode().put("optout_data", "optout_value"))
                        .build())
                .build();
    }

    private static OptoutRequest givenOptoutRequest(UnaryOperator<OptoutRequest.OptoutRequestBuilder> requestCustomizer,
                                                    OptoutSlot... slots) {
        return requestCustomizer.apply(OptoutRequest.builder()
                .publisher("publisher")
                .slots(List.of(slots))
                .cur(CurrencySettings.of("EUR", 1))
                .sdkVersion("prebid-server")
                .gdpr(0)
        ).build();
    }

    private static OptoutRequest givenOptoutRequest(OptoutSlot... slots) {
        return givenOptoutRequest(identity(), slots);
    }

    private static OptoutSlot givenSlot(UnaryOperator<OptoutSlot.OptoutSlotBuilder> slotCustomizer) {
        return slotCustomizer.apply(OptoutSlot.builder()
                        .id("123")
                        .adSlot("adSlot"))
                .build();
    }

    @SneakyThrows
    private String givenOptoutResponse(OptoutBid... optoutBid) {
        return mapper.writeValueAsString(OptoutResponse.of(List.of(optoutBid)));
    }

    private OptoutBid givenOptoutBid(UnaryOperator<OptoutBid.OptoutBidBuilder> bidCustomizer) {
        final OptoutBid.OptoutBidBuilder optoutBidBuilder = OptoutBid.builder()
                .requestId("imp1")
                .bidId("bid-1")
                .currency("EUR")
                .height(100)
                .width(200)
                .cpm(BigDecimal.valueOf(1.2))
                .ad("ad");
        return bidCustomizer.apply(optoutBidBuilder).build();
    }

    private static BidderCall<OptoutRequest> givenHttpCall(OptoutRequest request, String response) {
        return BidderCall.succeededHttp(
                HttpRequest.<OptoutRequest>builder().payload(request).build(),
                HttpResponse.of(200, null, response),
                null);
    }
}
