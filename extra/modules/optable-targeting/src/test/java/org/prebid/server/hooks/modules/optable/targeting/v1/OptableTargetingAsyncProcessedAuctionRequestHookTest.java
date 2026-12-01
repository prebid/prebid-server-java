package org.prebid.server.hooks.modules.optable.targeting.v1;

import com.iab.openrtb.request.BidRequest;
import io.vertx.core.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.activity.infrastructure.ActivityInfrastructure;
import org.prebid.server.execution.timeout.Timeout;
import org.prebid.server.hooks.execution.v1.InvocationResultImpl;
import org.prebid.server.hooks.execution.v1.auction.AuctionRequestPayloadImpl;
import org.prebid.server.hooks.modules.optable.targeting.model.ModuleContext;
import org.prebid.server.hooks.modules.optable.targeting.model.Status;
import org.prebid.server.hooks.modules.optable.targeting.model.config.OptableTargetingProperties;
import org.prebid.server.hooks.modules.optable.targeting.v1.core.ConfigResolver;
import org.prebid.server.hooks.modules.optable.targeting.v1.core.OptableTargetingFlowExecutor;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.InvocationResult;
import org.prebid.server.hooks.v1.InvocationStatus;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;
import org.prebid.server.settings.model.Account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OptableTargetingAsyncProcessedAuctionRequestHookTest extends BaseOptableTest {

    @Mock
    private OptableTargetingFlowExecutor optableTargetingFlowExecutor;

    @Mock
    private AuctionRequestPayload auctionRequestPayload;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private AuctionInvocationContext invocationContext;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private ActivityInfrastructure activityInfrastructure;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private Timeout timeout;

    private OptableTargetingAsyncProcessedAuctionRequestHook target;

    @BeforeEach
    void setUp() {
        target = new OptableTargetingAsyncProcessedAuctionRequestHook(
                new ConfigResolver(mapper, jsonMerger, givenOptableTargetingProperties(false)),
                optableTargetingFlowExecutor,
                0.01);

        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", "origin", true));
        when(invocationContext.auctionContext()).thenReturn(
                givenAuctionContext(activityInfrastructure, timeout, Account.builder().id("accountId").build()));
    }

    @Test
    void codeShouldReturnRightCode() {
        // when and then
        assertThat(target.code()).isEqualTo("optable-targeting-async-processed-auction-request-hook");
    }

    @Test
    void callShouldReturnResultFromFlowExecutorAndCreateModuleContextWhenModuleContextIsAbsent() {
        // given
        when(invocationContext.moduleContext()).thenReturn(null);
        final InvocationResult<AuctionRequestPayload> flowExecutorResult = givenInvocationResult();
        when(optableTargetingFlowExecutor.executeAsyncOptableTargetingFlow(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(flowExecutorResult));

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(future.result()).isSameAs(flowExecutorResult);

        final ArgumentCaptor<ModuleContext> moduleContextCaptor = ArgumentCaptor.forClass(ModuleContext.class);
        final ArgumentCaptor<OptableTargetingProperties> propertiesCaptor =
                ArgumentCaptor.forClass(OptableTargetingProperties.class);
        verify(optableTargetingFlowExecutor).executeAsyncOptableTargetingFlow(
                moduleContextCaptor.capture(), same(auctionRequestPayload), same(invocationContext),
                propertiesCaptor.capture());
        assertThat(moduleContextCaptor.getValue()).isNotNull();
        assertThat(propertiesCaptor.getValue())
                .returns("tenant", OptableTargetingProperties::getTenant)
                .returns("origin", OptableTargetingProperties::getOrigin);
    }

    @Test
    void callShouldReturnResultWithNoActionWhenEarlyOptableCallIsInitialized() {
        // given
        final ModuleContext moduleContext = new ModuleContext();
        moduleContext.setEarlyCallInitializationCompleted(true);
        when(invocationContext.moduleContext()).thenReturn(moduleContext);

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.no_action, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(result.payloadUpdate()).isNull();
        assertThat((ModuleContext) result.moduleContext()).isSameAs(moduleContext);

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    @Test
    void callShouldRetryEarlyNetworkCallInitializationWhenItWasNotCompletedOnRawAuctionRequestHookStep() {
        // given
        final ModuleContext moduleContext = new ModuleContext();
        when(invocationContext.moduleContext()).thenReturn(moduleContext);
        final InvocationResult<AuctionRequestPayload> flowExecutorResult = givenInvocationResult();
        when(optableTargetingFlowExecutor.executeAsyncOptableTargetingFlow(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(flowExecutorResult));

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.result()).isSameAs(flowExecutorResult);
        verify(optableTargetingFlowExecutor).executeAsyncOptableTargetingFlow(
                same(moduleContext), same(auctionRequestPayload), same(invocationContext), any());
    }

    @Test
    void callShouldFailAndCleanRequestWhenPropertiesAreInvalid() {
        // given
        target = new OptableTargetingAsyncProcessedAuctionRequestHook(
                new ConfigResolver(mapper, jsonMerger, givenOptableTargetingProperties("key", "tenant", null, false)),
                optableTargetingFlowExecutor,
                0.01);
        when(invocationContext.accountConfig()).thenReturn(givenAccountConfig("key", "tenant", null, true));
        final ModuleContext moduleContext = new ModuleContext();
        when(invocationContext.moduleContext()).thenReturn(moduleContext);

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(moduleContext.getEnrichRequestStatus().getStatus()).isEqualTo(Status.FAIL);

        final BidRequest cleanedBidRequest = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())))
                .bidRequest();
        assertThat(cleanedBidRequest.getUser().getExt().getProperty("optable")).isNull();

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    @Test
    void callShouldSkipEnrichmentAndCleanRequestWhenTrafficSourceIsInvalid() {
        // given
        final ModuleContext moduleContext = new ModuleContext();
        when(invocationContext.moduleContext()).thenReturn(moduleContext);
        final BidRequest bidRequestWithoutTrafficSource = givenBidRequest(
                bidRequestCustomizer -> bidRequestCustomizer.site(null).app(null));
        when(invocationContext.auctionContext()).thenReturn(
                givenAuctionContext(activityInfrastructure, timeout, Account.builder().id("accountId").build())
                        .toBuilder()
                        .bidRequest(bidRequestWithoutTrafficSource)
                        .build());

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.succeeded()).isTrue();

        final InvocationResult<AuctionRequestPayload> result = future.result();
        assertThat(result).isNotNull()
                .returns(InvocationStatus.success, InvocationResult::status)
                .returns(InvocationAction.update, InvocationResult::action)
                .extracting(InvocationResult::errors).isNull();
        assertThat(moduleContext.isShouldSkipEnrichment()).isTrue();

        final BidRequest cleanedBidRequest = result.payloadUpdate()
                .apply(AuctionRequestPayloadImpl.of(givenBidRequestWithUser(givenUser())))
                .bidRequest();
        assertThat(cleanedBidRequest.getUser().getExt().getProperty("optable")).isNull();

        verify(optableTargetingFlowExecutor, never()).executeAsyncOptableTargetingFlow(any(), any(), any(), any());
    }

    private InvocationResult<AuctionRequestPayload> givenInvocationResult() {
        return InvocationResultImpl.<AuctionRequestPayload>builder()
                .status(InvocationStatus.success)
                .action(InvocationAction.update)
                .build();
    }
}
