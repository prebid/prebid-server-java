package org.prebid.server.hooks.modules.optable.targeting.v1.core;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Data;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Eid;
import com.iab.openrtb.request.Geo;
import com.iab.openrtb.request.User;
import io.vertx.core.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.activity.Activity;
import org.prebid.server.activity.infrastructure.ActivityInfrastructure;
import org.prebid.server.auction.IpAddressHelper;
import org.prebid.server.auction.gpp.model.GppContext;
import org.prebid.server.auction.model.AuctionContext;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdActivityMask;
import org.prebid.server.auction.privacy.enforcement.mask.UserFpdTcfMask;
import org.prebid.server.execution.timeout.Timeout;
import org.prebid.server.hooks.modules.optable.targeting.model.App;
import org.prebid.server.hooks.modules.optable.targeting.model.OptableAttributes;
import org.prebid.server.hooks.modules.optable.targeting.model.config.OptableTargetingProperties;
import org.prebid.server.hooks.modules.optable.targeting.model.openrtb.TargetingResult;
import org.prebid.server.hooks.modules.optable.targeting.v1.BaseOptableTest;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;
import org.prebid.server.proto.openrtb.ext.request.ExtUser;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class TargetingRequestExecutorTest extends BaseOptableTest {

    @Mock
    private ActivityInfrastructure activityInfrastructure;

    @Mock
    private OptableTargeting optableTargeting;

    @Mock
    private IpAddressHelper ipAddressHelper;

    @Mock
    private AuctionRequestPayload auctionRequestPayload;

    @Mock
    private AuctionInvocationContext invocationContext;

    @Mock
    private Timeout timeout;

    private TargetingRequestExecutor target;

    @BeforeEach
    public void setUp() {
        target = new TargetingRequestExecutor(
                optableTargeting,
                new UserFpdActivityMask(new UserFpdTcfMask(ipAddressHelper)),
                ipAddressHelper,
                0.01);
    }

    @Test
    public void makeRequestShouldNotMaskBidRequestWhenAllActivitiesAllowed() {
        // given
        final User user = User.builder()
                .id("userId")
                .eids(List.of(Eid.builder().source("source").build()))
                .geo(Geo.builder().country("country").build())
                .ext(givenExtUserWithId5Signature("signature"))
                .build();
        final Device device = Device.builder()
                .ip("1.2.3.4")
                .ipv6("2001:db8::1")
                .ua("userAgent")
                .ifa("ifa")
                .geo(Geo.builder().lat(10.5F).lon(20.25F).build())
                .build();
        final com.iab.openrtb.request.App app = com.iab.openrtb.request.App.builder()
                .bundle("com.example.app")
                .ver("1.2.3")
                .build();
        final BidRequest bidRequest = BidRequest.builder()
                .user(user)
                .device(device)
                .app(app)
                .build();
        givenAuctionContext(bidRequest);
        when(activityInfrastructure.isAllowed(any(), any())).thenReturn(true);

        final Future<TargetingResult> targetingFuture = Future.succeededFuture(givenTargetingResult());
        when(optableTargeting.getTargeting(any(), any(), any(), any())).thenReturn(targetingFuture);
        final OptableTargetingProperties properties = givenOptableTargetingProperties(false);

        // when
        final Future<TargetingResult> result = target.makeRequest(
                auctionRequestPayload, invocationContext, properties, timeout);

        // then
        assertThat(result).isSameAs(targetingFuture);

        final ArgumentCaptor<BidRequest> bidRequestCaptor = ArgumentCaptor.forClass(BidRequest.class);
        final ArgumentCaptor<OptableAttributes> attributesCaptor = ArgumentCaptor.forClass(OptableAttributes.class);
        verify(optableTargeting).getTargeting(
                same(properties), bidRequestCaptor.capture(), attributesCaptor.capture(), same(timeout));

        assertThat(bidRequestCaptor.getValue().getUser()).isSameAs(user);
        assertThat(bidRequestCaptor.getValue().getDevice()).isSameAs(device);
        assertThat(attributesCaptor.getValue()).isNotNull()
                .returns(List.of("1.2.3.4", "2001:db8::1"), OptableAttributes::getIps)
                .returns("userAgent", OptableAttributes::getUserAgent)
                .returns("signature", OptableAttributes::getId5Signature)
                .returns(App.of("com.example.app", "1.2.3"), OptableAttributes::getApp)
                .returns(100L, OptableAttributes::getTimeout);
    }

    @Test
    public void makeRequestShouldMaskUserFpdAndEidsWhenTheirTransmitIsNotAllowed() {
        // given
        final User user = User.builder()
                .id("userId")
                .yob(1)
                .gender("gender")
                .keywords("keywords")
                .data(List.of(Data.builder().id("dataId").build()))
                .eids(List.of(Eid.builder().source("source").build()))
                .geo(Geo.builder().country("country").build())
                .ext(givenExtUserWithId5Signature("signature"))
                .build();
        final Device device = Device.builder()
                .ip("1.2.3.4")
                .ua("userAgent")
                .ifa("ifa")
                .build();
        final BidRequest bidRequest = BidRequest.builder().user(user).device(device).build();
        givenAuctionContext(bidRequest);

        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_UFPD), any())).thenReturn(false);
        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_EIDS), any())).thenReturn(false);
        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_GEO), any())).thenReturn(true);

        final Future<TargetingResult> targetingFuture = Future.succeededFuture(givenTargetingResult());
        when(optableTargeting.getTargeting(any(), any(), any(), any())).thenReturn(targetingFuture);

        // when
        target.makeRequest(
                auctionRequestPayload, invocationContext, givenOptableTargetingProperties(false), timeout);

        // then
        final ArgumentCaptor<BidRequest> bidRequestCaptor = ArgumentCaptor.forClass(BidRequest.class);
        final ArgumentCaptor<OptableAttributes> attributesCaptor = ArgumentCaptor.forClass(OptableAttributes.class);
        verify(optableTargeting).getTargeting(any(), bidRequestCaptor.capture(), attributesCaptor.capture(), any());

        assertThat(bidRequestCaptor.getValue().getUser()).isNull();
        assertThat(bidRequestCaptor.getValue().getDevice()).isEqualTo(Device.builder()
                .ip("1.2.3.4")
                .ua("userAgent")
                .build());
        assertThat(attributesCaptor.getValue()).isNotNull()
                .returns(List.of("1.2.3.4"), OptableAttributes::getIps)
                .returns("userAgent", OptableAttributes::getUserAgent)
                .returns(null, OptableAttributes::getId5Signature);
    }

    @Test
    public void makeRequestShouldMaskEidsWhenTheirTransmitIsNotAllowed() {
        // given
        final User user = User.builder()
                .id("userId")
                .eids(List.of(Eid.builder().source("source").build()))
                .geo(Geo.builder().country("country").build())
                .ext(givenExtUserWithId5Signature("signature"))
                .build();
        final BidRequest bidRequest = BidRequest.builder().user(user).build();
        givenAuctionContext(bidRequest);

        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_UFPD), any())).thenReturn(true);
        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_EIDS), any())).thenReturn(false);
        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_GEO), any())).thenReturn(true);

        final Future<TargetingResult> targetingFuture = Future.succeededFuture(givenTargetingResult());
        when(optableTargeting.getTargeting(any(), any(), any(), any())).thenReturn(targetingFuture);

        // when
        target.makeRequest(
                auctionRequestPayload, invocationContext, givenOptableTargetingProperties(false), timeout);

        // then
        final ArgumentCaptor<BidRequest> bidRequestCaptor = ArgumentCaptor.forClass(BidRequest.class);
        final ArgumentCaptor<OptableAttributes> attributesCaptor = ArgumentCaptor.forClass(OptableAttributes.class);
        verify(optableTargeting).getTargeting(any(), bidRequestCaptor.capture(), attributesCaptor.capture(), any());

        final User maskedUser = bidRequestCaptor.getValue().getUser();
        assertThat(maskedUser).isNotNull()
                .returns("userId", User::getId)
                .returns(Geo.builder().country("country").build(), User::getGeo);
        assertThat(maskedUser.getEids()).isNull();
        assertThat(attributesCaptor.getValue())
                .returns("signature", OptableAttributes::getId5Signature);
    }

    @Test
    public void makeRequestShouldMaskDeviceIpAndGeoWhenGeoTransmitIsNotAllowed() {
        // given
        final User user = User.builder()
                .ext(givenExtUserWithId5Signature("signature"))
                .build();
        final Device device = Device.builder()
                .ip("1.2.3.4")
                .ipv6("2001:db8::1")
                .ua("userAgent")
                .ifa("ifa")
                .geo(Geo.builder().lat(10.5F).lon(20.25F).city("city").zip("zip").build())
                .build();
        final BidRequest bidRequest = BidRequest.builder().user(user).device(device).build();
        givenAuctionContext(bidRequest);

        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_UFPD), any())).thenReturn(true);
        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_EIDS), any())).thenReturn(true);
        when(activityInfrastructure.isAllowed(eq(Activity.TRANSMIT_GEO), any())).thenReturn(false);
        when(ipAddressHelper.maskIpv4("1.2.3.4")).thenReturn("1.2.3.0");
        when(ipAddressHelper.anonymizeIpv6("2001:db8::1")).thenReturn("2001:db8::");

        final Future<TargetingResult> targetingFuture = Future.succeededFuture(givenTargetingResult());
        when(optableTargeting.getTargeting(any(), any(), any(), any())).thenReturn(targetingFuture);

        // when
        target.makeRequest(
                auctionRequestPayload, invocationContext, givenOptableTargetingProperties(false), timeout);

        // then
        final ArgumentCaptor<BidRequest> bidRequestCaptor = ArgumentCaptor.forClass(BidRequest.class);
        final ArgumentCaptor<OptableAttributes> attributesCaptor = ArgumentCaptor.forClass(OptableAttributes.class);
        verify(optableTargeting).getTargeting(any(), bidRequestCaptor.capture(), attributesCaptor.capture(), any());

        assertThat(bidRequestCaptor.getValue().getUser()).isSameAs(user);
        assertThat(bidRequestCaptor.getValue().getDevice()).isEqualTo(Device.builder()
                .ip("1.2.3.0")
                .ipv6("2001:db8::")
                .ua("userAgent")
                .ifa("ifa")
                .geo(Geo.builder().lat(10.5F).lon(20.25F).build())
                .build());
        assertThat(attributesCaptor.getValue()).isNotNull()
                .returns(List.of("1.2.3.0", "2001:db8::"), OptableAttributes::getIps)
                .returns("userAgent", OptableAttributes::getUserAgent)
                .returns("signature", OptableAttributes::getId5Signature);
    }

    private ExtUser givenExtUserWithId5Signature(String signature) {
        final ObjectNode optable = mapper.createObjectNode();
        optable.set("id5_signature", TextNode.valueOf(signature));

        final ExtUser extUser = ExtUser.builder().build();
        extUser.addProperty("optable", optable);
        return extUser;
    }

    private void givenAuctionContext(BidRequest bidRequest) {
        final AuctionContext auctionContext = AuctionContext.builder()
                .bidRequest(bidRequest)
                .gppContext(mock(GppContext.class))
                .activityInfrastructure(activityInfrastructure)
                .build();
        when(auctionRequestPayload.bidRequest()).thenReturn(bidRequest);
        when(invocationContext.auctionContext()).thenReturn(auctionContext);
    }
}
