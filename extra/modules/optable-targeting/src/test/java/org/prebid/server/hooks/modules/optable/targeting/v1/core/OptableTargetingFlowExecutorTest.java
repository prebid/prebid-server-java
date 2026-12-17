package org.prebid.server.hooks.modules.optable.targeting.v1.core;

import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.User;
import io.vertx.core.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.auction.model.AuctionContext;
import org.prebid.server.execution.timeout.Timeout;
import org.prebid.server.execution.timeout.TimeoutFactory;
import org.prebid.server.hooks.execution.v1.auction.AuctionRequestPayloadImpl;
import org.prebid.server.hooks.modules.optable.targeting.model.EnrichmentStatus;
import org.prebid.server.hooks.modules.optable.targeting.model.ModuleContext;
import org.prebid.server.hooks.modules.optable.targeting.model.config.OptableTargetingProperties;
import org.prebid.server.hooks.modules.optable.targeting.model.openrtb.TargetingResult;
import org.prebid.server.hooks.modules.optable.targeting.v1.BaseOptableTest;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.InvocationResult;
import org.prebid.server.hooks.v1.InvocationStatus;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;
import org.prebid.server.settings.model.Account;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class OptableTargetingFlowExecutorTest extends BaseOptableTest {

    @Mock
    private BidderEnrichmentSampler bidderEnrichmentSampler;

    @Mock
    private TargetingRequestExecutor targetingRequestExecutor;

    @Mock
    private AuctionRequestPayload auctionRequestPayload;

    @Mock
    private AuctionInvocationContext invocationContext;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private TimeoutFactory timeoutFactory;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private Timeout timeout;

    private OptableTargetingFlowExecutor target;

    @BeforeEach
    public void setUp() {
        target = new OptableTargetingFlowExecutor(
                bidderEnrichmentSampler,
                targetingRequestExecutor,
                timeoutFactory,
                0.01);
    }

    @Test
    public void executeAsyncOptableTargetingFlowShouldProceedWhenBidRequestIsValid() {
        // given
        final BidRequest bidRequest = givenBidRequest(request -> request.imp(List.of(
                givenImp(imp -> imp.ext(givenPrebidBidderExt("bidderA"))))));
        givenInvocationContext(bidRequest);
        final Future<TargetingResult> targetingResultFuture = Future.succeededFuture(givenTargetingResult());
        when(bidderEnrichmentSampler.sample(any(), any())).thenReturn(Set.of("bidder"));
        when(timeoutFactory.create(anyLong())).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any())).thenReturn(targetingResultFuture);
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeAsyncOptableTargetingFlow(
                moduleContext, auctionRequestPayload, invocationContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(result.payloadUpdate()).isNotNull();
        assertThat(moduleContext.getBiddersToEnrich()).containsExactly("bidder");
        assertThat(moduleContext.getOptableTargetingCall()).isSameAs(targetingResultFuture);
        assertThat(moduleContext.isEarlyCallInitializationCompleted()).isFalse();

        verify(timeoutFactory).create(400L);
        verify(targetingRequestExecutor).makeRequest(any(), any(), any(), same(timeout));
    }

    @Test
    public void executeAsyncOptableTargetingFlowShouldCreateTimeoutFromConfiguredApiCallTimeout() {
        // given
        final BidRequest bidRequest = givenBidRequest(request -> request.imp(List.of(
                givenImp(imp -> imp.ext(givenPrebidBidderExt("bidderA"))))));
        givenInvocationContext(bidRequest);
        when(bidderEnrichmentSampler.sample(any(), any())).thenReturn(Set.of("bidder"));
        when(timeoutFactory.create(anyLong())).thenReturn(timeout);
        final OptableTargetingProperties properties = givenOptableTargetingProperties(false);
        properties.setApiCallTimeout(700L);

        // when
        target.executeAsyncOptableTargetingFlow(
                new ModuleContext(), auctionRequestPayload, invocationContext, properties);

        // then
        verify(timeoutFactory).create(700L);
        verify(targetingRequestExecutor).makeRequest(any(), any(), any(), same(timeout));
    }

    @Test
    public void executeAsyncOptableTargetingFlowShouldCleanRequestWhenNoBiddersToEnrich() {
        // given
        final BidRequest bidRequest = givenBidRequest(request -> request.imp(List.of(
                givenImp(imp -> imp.ext(givenPrebidBidderExt("bidderA"))))));
        givenInvocationContext(bidRequest);
        when(bidderEnrichmentSampler.sample(any(), any())).thenReturn(Set.of());
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeAsyncOptableTargetingFlow(
                moduleContext, auctionRequestPayload, invocationContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(result.payloadUpdate()).isNotNull();
        assertThat(moduleContext.getBiddersToEnrich()).isNull();
        assertThat(moduleContext.getOptableTargetingCall()).isNull();
        assertThat(moduleContext.isEarlyCallInitializationCompleted()).isFalse();

        final AuctionRequestPayload cleanedPayload = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())));
        assertThat(cleanedPayload.bidRequest().getUser().getExt().getProperty("optable")).isNull();
    }

    @Test
    public void executeAsyncOptableTargetingFlowShouldCleanRequestWhenBiddersToEnrichExist() {
        // given
        final BidRequest bidRequest = givenBidRequest(request -> request.imp(List.of(
                givenImp(imp -> imp.ext(givenPrebidBidderExt("bidderA"))))));
        givenInvocationContext(bidRequest);
        final Future<TargetingResult> targetingResultFuture = Future.succeededFuture(givenTargetingResult());
        when(bidderEnrichmentSampler.sample(any(), any())).thenReturn(Set.of("bidder"));
        when(timeoutFactory.create(anyLong())).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any())).thenReturn(targetingResultFuture);
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeAsyncOptableTargetingFlow(
                moduleContext, auctionRequestPayload, invocationContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(moduleContext.getBiddersToEnrich()).containsExactly("bidder");
        assertThat(moduleContext.getOptableTargetingCall()).isSameAs(targetingResultFuture);

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result.payloadUpdate()).isNotNull();

        final AuctionRequestPayload cleanedPayload = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())));
        assertThat(cleanedPayload.bidRequest().getUser().getExt().getProperty("optable")).isNull();
    }

    @Test
    public void executeSyncOptableTargetingFlowShouldCleanAndEnrichRequestWhenTargetingCallSucceeds() {
        // given
        final TargetingResult targetingResult = givenTargetingResult();
        when(invocationContext.timeout()).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(targetingResult));
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeSyncOptableTargetingFlow(
                auctionRequestPayload, invocationContext, moduleContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(result.analyticsTags()).isNotNull();
        assertThat(moduleContext.getTargeting()).isSameAs(targetingResult.getAudience());
        assertThat(moduleContext.getEnrichRequestStatus()).isEqualTo(EnrichmentStatus.success());

        final AuctionRequestPayload enrichedPayload = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())));
        final User user = enrichedPayload.bidRequest().getUser();
        final org.prebid.server.hooks.modules.optable.targeting.model.openrtb.User targetingUser =
                targetingResult.getOrtb2().getUser();
        assertThat(user.getExt().getProperty("optable")).isNull();
        assertThat(user.getEids()).isEqualTo(targetingUser.getEids());
        assertThat(user.getData()).isEqualTo(targetingUser.getData());

        verify(targetingRequestExecutor).makeRequest(any(), any(), any(), same(timeout));
    }

    @Test
    public void executeSyncOptableTargetingFlowShouldCleanRequestWhenTargetingCallFails() {
        // given
        when(invocationContext.timeout()).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any()))
                .thenReturn(Future.failedFuture("error"));
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeSyncOptableTargetingFlow(
                auctionRequestPayload, invocationContext, moduleContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(result.analyticsTags()).isNotNull();
        assertThat(moduleContext.getEnrichRequestStatus()).isEqualTo(EnrichmentStatus.failure());
        assertThat(moduleContext.getTargeting()).isNull();

        final AuctionRequestPayload cleanedPayload = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())));
        assertThat(cleanedPayload.bidRequest().getUser().getExt().getProperty("optable")).isNull();
        assertThat(cleanedPayload.bidRequest().getUser().getEids()).isNull();
    }

    @Test
    public void executeSyncOptableTargetingFlowShouldCleanRequestWhenPropertiesAreInvalid() {
        // given
        final OptableTargetingProperties properties = givenOptableTargetingProperties(false);
        properties.setTenant(null);
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeSyncOptableTargetingFlow(
                auctionRequestPayload, invocationContext, moduleContext, properties);

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(moduleContext.getEnrichRequestStatus()).isEqualTo(EnrichmentStatus.failure());

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result.payloadUpdate()).isNotNull();

        final AuctionRequestPayload cleanedPayload = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())));
        assertThat(cleanedPayload.bidRequest().getUser().getExt().getProperty("optable")).isNull();

        verify(targetingRequestExecutor, never()).makeRequest(any(), any(), any(), any());
    }

    @Test
    public void executeSyncOptableTargetingFlowShouldSetId5SignatureWhenTargetingResultContainsId5Signature() {
        // given
        final TargetingResult targetingResult = givenTargetingResult(
                List.of(givenId5Eid("refValue")), null, givenRefsObject("refValue", "id5Signature"));
        when(invocationContext.timeout()).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(targetingResult));
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeSyncOptableTargetingFlow(
                auctionRequestPayload, invocationContext, moduleContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(moduleContext.getId5Signature()).isEqualTo("id5Signature");
    }

    @Test
    public void executeSyncOptableTargetingFlowShouldLeaveId5SignatureNullWhenTargetingResultHasNoId5Signature() {
        // given
        when(invocationContext.timeout()).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(givenTargetingResult()));
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeSyncOptableTargetingFlow(
                auctionRequestPayload, invocationContext, moduleContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(moduleContext.getId5Signature()).isNull();
    }

    @Test
    public void executeSyncOptableTargetingFlowShouldCleanRequestWhenTargetingCallReturnsNoResult() {
        // given
        when(invocationContext.timeout()).thenReturn(timeout);
        when(targetingRequestExecutor.makeRequest(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(null));
        final ModuleContext moduleContext = new ModuleContext();

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.executeSyncOptableTargetingFlow(
                auctionRequestPayload, invocationContext, moduleContext, givenOptableTargetingProperties(false));

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(moduleContext.getEnrichRequestStatus()).isEqualTo(EnrichmentStatus.failure());

        final AuctionRequestPayload cleanedPayload = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())));
        assertThat(cleanedPayload.bidRequest().getUser().getExt().getProperty("optable")).isNull();
    }

    private void givenInvocationContext(BidRequest bidRequest) {
        when(invocationContext.auctionContext()).thenReturn(
                AuctionContext.builder()
                        .bidRequest(bidRequest)
                        .account(Account.builder().id("accountId").build())
                        .build());
    }
}
