package org.prebid.server.hooks.modules.optable.targeting.v1;

import com.iab.openrtb.request.BidRequest;
import io.vertx.core.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.prebid.server.activity.infrastructure.ActivityInfrastructure;
import org.prebid.server.execution.timeout.Timeout;
import org.prebid.server.hooks.execution.v1.InvocationResultImpl;
import org.prebid.server.hooks.modules.optable.targeting.model.ModuleContext;
import org.prebid.server.hooks.modules.optable.targeting.model.Status;
import org.prebid.server.hooks.modules.optable.targeting.v1.core.ConfigResolver;
import org.prebid.server.hooks.modules.optable.targeting.v1.core.OptableTargetingFlowExecutor;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.InvocationResult;
import org.prebid.server.hooks.v1.InvocationStatus;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;
import org.prebid.server.proto.openrtb.ext.request.ExtRequest;
import org.prebid.server.proto.openrtb.ext.request.ExtRequestPrebid;
import org.prebid.server.proto.openrtb.ext.request.ExtStoredRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@MockitoSettings(strictness = Strictness.LENIENT)
@ExtendWith(MockitoExtension.class)
public class OptableTargetingRawAuctionRequestHookTest extends BaseOptableTest {

    @Mock
    private OptableTargetingFlowExecutor optableTargetingFlowExecutor;

    @Mock
    private AuctionRequestPayload auctionRequestPayload;

    @Mock
    private ActivityInfrastructure activityInfrastructure;

    @Mock
    private Timeout timeout;

    @Mock
    private AuctionInvocationContext invocationContext;

    private OptableTargetingRawAuctionRequestHook target;

    @BeforeEach
    public void setUp() {
        target = new OptableTargetingRawAuctionRequestHook(
                new ConfigResolver(mapper, jsonMerger, givenOptableTargetingProperties(false)),
                optableTargetingFlowExecutor,
                0.01);
        when(invocationContext.auctionContext()).thenReturn(givenAuctionContext(activityInfrastructure, timeout));
    }

    @Test
    public void shouldHaveRightCode() {
        // when and then
        assertThat(target.code()).isEqualTo("optable-targeting-raw-auction-request-hook");
    }

    @Test
    public void shouldInjectEarlyNetworkCallToModuleContext() {
        // given
        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", "origin", true));
        final InvocationResult<AuctionRequestPayload> flowExecutorResult = givenInvocationResult();
        when(optableTargetingFlowExecutor.executeAsyncOptableTargetingFlow(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(flowExecutorResult));

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.result()).isSameAs(flowExecutorResult);

        final ArgumentCaptor<ModuleContext> moduleContextCaptor = ArgumentCaptor.forClass(ModuleContext.class);
        verify(optableTargetingFlowExecutor).executeAsyncOptableTargetingFlow(
                moduleContextCaptor.capture(), same(auctionRequestPayload), same(invocationContext), any());
        assertThat(moduleContextCaptor.getValue().isEarlyCallInitializationCompleted()).isTrue();
    }

    @Test
    public void shouldNotInjectEarlyNetworkCallToModuleContextWhenOriginIsAbsentInAccountConfiguration() {
        // given
        target = new OptableTargetingRawAuctionRequestHook(
                new ConfigResolver(mapper, jsonMerger, givenOptableTargetingProperties("key", "tenant", null, true)),
                optableTargetingFlowExecutor,
                0.01);
        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", null, true));

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action);
        final ModuleContext moduleContext = (ModuleContext) result.moduleContext();
        assertThat(moduleContext.getEnrichRequestStatus().getStatus()).isEqualTo(Status.FAIL);
        assertThat(moduleContext.isEarlyCallInitializationCompleted()).isFalse();

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    @Test
    public void shouldNotInjectEarlyNetworkCallWhenTrafficSourceIsInvalid() {
        // given
        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", "origin", true));
        final BidRequest bidRequestWithoutTrafficSource = givenBidRequest(
                bidRequestCustomizer -> bidRequestCustomizer.site(null).app(null));
        when(invocationContext.auctionContext()).thenReturn(
                givenAuctionContext(activityInfrastructure, timeout)
                        .toBuilder()
                        .bidRequest(bidRequestWithoutTrafficSource)
                        .build());

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.no_action, InvocationResult::action);
        assertThat(result.payloadUpdate()).isNull();

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    @Test
    public void shouldNotInjectEarlyNetworkCallToModuleContextWhenAnyImpIsStoredImp() {
        // given
        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", "origin", true));
        final BidRequest bidRequestWithStoredImp = givenBidRequest(request -> request.imp(List.of(
                givenImp(imp -> imp.ext(givenPrebidBidderExt("bidderA"))),
                givenImp(imp -> imp.ext(givenStoredImpExt())))));
        when(invocationContext.auctionContext()).thenReturn(
                givenAuctionContext(activityInfrastructure, timeout)
                        .toBuilder()
                        .bidRequest(bidRequestWithStoredImp)
                        .build());

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.no_action, InvocationResult::action);
        final ModuleContext moduleContext = (ModuleContext) result.moduleContext();
        assertThat(moduleContext.isEarlyCallInitializationCompleted()).isFalse();

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    @Test
    public void shouldNotInjectEarlyNetworkCallToModuleContextWhenBidRequestReferencesStoredRequest() {
        // given
        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", "origin", true));
        final BidRequest bidRequestWithStoredRequest = givenBidRequest(request -> request
                .imp(List.of(givenImp(imp -> imp.ext(givenPrebidBidderExt("bidderA")))))
                .ext(givenStoredRequestExt()));
        when(invocationContext.auctionContext()).thenReturn(
                givenAuctionContext(activityInfrastructure, timeout)
                        .toBuilder()
                        .bidRequest(bidRequestWithStoredRequest)
                        .build());

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.no_action, InvocationResult::action);
        assertThat(result.payloadUpdate()).isNull();

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    private ExtRequest givenStoredRequestExt() {
        return ExtRequest.of(ExtRequestPrebid.builder()
                .storedrequest(ExtStoredRequest.of("storedRequestId"))
                .build());
    }

    private InvocationResult<AuctionRequestPayload> givenInvocationResult() {
        return InvocationResultImpl.<AuctionRequestPayload>builder()
                .status(InvocationStatus.success)
                .action(InvocationAction.update)
                .build();
    }
}
