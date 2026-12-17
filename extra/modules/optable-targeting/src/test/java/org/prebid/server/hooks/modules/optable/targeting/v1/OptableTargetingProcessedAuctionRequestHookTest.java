package org.prebid.server.hooks.modules.optable.targeting.v1;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.vertx.core.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.hooks.execution.v1.InvocationResultImpl;
import org.prebid.server.hooks.modules.optable.targeting.model.ModuleContext;
import org.prebid.server.hooks.modules.optable.targeting.model.config.OptableTargetingProperties;
import org.prebid.server.hooks.modules.optable.targeting.v1.core.ConfigResolver;
import org.prebid.server.hooks.modules.optable.targeting.v1.core.OptableTargetingFlowExecutor;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.InvocationResult;
import org.prebid.server.hooks.v1.InvocationStatus;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("deprecation")
@ExtendWith(MockitoExtension.class)
class OptableTargetingProcessedAuctionRequestHookTest extends BaseOptableTest {

    @Mock
    private ConfigResolver configResolver;

    @Mock
    private OptableTargetingFlowExecutor optableTargetingFlowExecutor;

    @Mock
    private AuctionRequestPayload auctionRequestPayload;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private AuctionInvocationContext invocationContext;

    private OptableTargetingProcessedAuctionRequestHook target;

    @BeforeEach
    void setUp() {
        target = new OptableTargetingProcessedAuctionRequestHook(configResolver, optableTargetingFlowExecutor);
    }

    @Test
    void codeShouldReturnRightCode() {
        // when and then
        assertThat(target.code()).isEqualTo("optable-targeting-processed-auction-request-hook");
    }

    @Test
    void callShouldInvokeSyncOptableTargetingFlowWithResolvedPropertiesAndNewModuleContextWhenModuleContextIsAbsent() {
        // given
        final ObjectNode accountConfig = mapper.createObjectNode();
        when(invocationContext.moduleContext()).thenReturn(null);
        when(invocationContext.accountConfig()).thenReturn(accountConfig);
        final OptableTargetingProperties properties = givenOptableTargetingProperties(false);
        when(configResolver.resolve(accountConfig)).thenReturn(properties);
        final InvocationResult<AuctionRequestPayload> flowExecutorResult = givenInvocationResult();
        when(optableTargetingFlowExecutor.executeSyncOptableTargetingFlow(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(flowExecutorResult));

        // when
        final Future<InvocationResult<AuctionRequestPayload>> future = target.call(
                auctionRequestPayload, invocationContext);

        // then
        assertThat(future.result()).isSameAs(flowExecutorResult);

        final ArgumentCaptor<ModuleContext> moduleContextCaptor = ArgumentCaptor.forClass(ModuleContext.class);
        verify(configResolver).resolve(accountConfig);
        verify(optableTargetingFlowExecutor).executeSyncOptableTargetingFlow(
                same(auctionRequestPayload), same(invocationContext), moduleContextCaptor.capture(),
                same(properties));
        assertThat(moduleContextCaptor.getValue()).isNotNull();
    }

    @Test
    void callShouldInvokeSyncOptableTargetingFlowWithModuleContextFromInvocationContext() {
        // given
        final ModuleContext moduleContext = new ModuleContext();
        when(invocationContext.moduleContext()).thenReturn(moduleContext);
        when(invocationContext.accountConfig()).thenReturn(mapper.createObjectNode());
        when(configResolver.resolve(any())).thenReturn(givenOptableTargetingProperties(false));
        when(optableTargetingFlowExecutor.executeSyncOptableTargetingFlow(any(), any(), any(), any()))
                .thenReturn(Future.succeededFuture(givenInvocationResult()));

        // when
        target.call(auctionRequestPayload, invocationContext);

        // then
        verify(optableTargetingFlowExecutor).executeSyncOptableTargetingFlow(
                same(auctionRequestPayload), same(invocationContext), same(moduleContext), any());
    }

    private InvocationResult<AuctionRequestPayload> givenInvocationResult() {
        return InvocationResultImpl.<AuctionRequestPayload>builder()
                .status(InvocationStatus.success)
                .action(InvocationAction.update)
                .build();
    }
}
