package org.prebid.server.hooks.modules.intentiq.identity.cache;

import com.aerospike.client.AerospikeException;
import com.aerospike.client.Bin;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.Key;
import com.aerospike.client.Record;
import com.aerospike.client.ResultCode;
import com.aerospike.client.async.EventLoopType;
import com.aerospike.client.async.EventPolicy;
import com.aerospike.client.async.NettyEventLoops;
import com.aerospike.client.listener.DeleteListener;
import com.aerospike.client.listener.RecordListener;
import com.aerospike.client.listener.WriteListener;
import com.aerospike.client.policy.Policy;
import com.aerospike.client.policy.WritePolicy;
import io.vertx.core.Context;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.VertxInternal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
public class AerospikeIdentityStoreTest {

    @Mock
    private IAerospikeClient client;

    private Vertx vertx;

    private NettyEventLoops eventLoops;

    private AerospikeIdentityStore target;

    @BeforeEach
    public void setUp() {
        vertx = Vertx.vertx();
        eventLoops = new NettyEventLoops(
                new EventPolicy(), ((VertxInternal) vertx).nettyEventLoopGroup(), EventLoopType.NETTY_NIO);
        target = new AerospikeIdentityStore(client, eventLoops, vertx, "ns", "iiq", 100);
    }

    @AfterEach
    public void tearDown() {
        vertx.close();
    }

    @Test
    public void getShouldReturnStoredValue() {
        // given
        doAnswer(invocation -> {
            invocation.<RecordListener>getArgument(1).onSuccess(invocation.getArgument(3),
                    new Record(Map.of("v", "cached"), 1, 100));
            return null;
        }).when(client).get(any(), any(RecordListener.class), any(Policy.class), any(Key.class), eq("v"));

        // when
        final Future<String> result = target.get("key");

        // then
        assertThat(result.result()).isEqualTo("cached");
        final ArgumentCaptor<Key> key = ArgumentCaptor.forClass(Key.class);
        verify(client).get(any(), any(RecordListener.class), any(Policy.class), key.capture(), eq("v"));
        assertThat(key.getValue().namespace).isEqualTo("ns");
        assertThat(key.getValue().setName).isEqualTo("iiq");
        assertThat(key.getValue().userKey.toString()).isEqualTo("key");
    }

    @Test
    public void getShouldReturnNullWhenRecordIsMissing() {
        // given
        doAnswer(invocation -> {
            invocation.<RecordListener>getArgument(1).onSuccess(invocation.getArgument(3), null);
            return null;
        }).when(client).get(any(), any(RecordListener.class), any(Policy.class), any(Key.class), eq("v"));

        // when
        final Future<String> result = target.get("key");

        // then
        assertThat(result.succeeded()).isTrue();
        assertThat(result.result()).isNull();
    }

    @Test
    public void getShouldFailWhenAerospikeFails() {
        // given
        doAnswer(invocation -> {
            invocation.<RecordListener>getArgument(1).onFailure(new AerospikeException(ResultCode.TIMEOUT));
            return null;
        }).when(client).get(any(), any(RecordListener.class), any(Policy.class), any(Key.class), eq("v"));

        // when and then
        assertThat(target.get("key").failed()).isTrue();
    }

    @Test
    public void getShouldUseEventLoopOfCallerContext() {
        // given
        final ContextInternal context = (ContextInternal) vertx.getOrCreateContext();

        // when
        context.runOnContext(ignored -> target.get("key"));

        // then
        verify(client, timeout(5000)).get(
                same(eventLoops.get(context.nettyEventLoop())),
                any(RecordListener.class),
                any(Policy.class),
                any(Key.class),
                eq("v"));
    }

    @Test
    public void getShouldCompleteOnCallerContext() throws Exception {
        // given
        doAnswer(invocation -> {
            new Thread(() -> invocation.<RecordListener>getArgument(1).onSuccess(null, null)).start();
            return null;
        }).when(client).get(any(), any(RecordListener.class), any(Policy.class), any(Key.class), eq("v"));

        final Context context = vertx.getOrCreateContext();
        final CompletableFuture<Context> completionContext = new CompletableFuture<>();

        // when
        context.runOnContext(ignored -> target.get("key")
                .onComplete(result -> completionContext.complete(Vertx.currentContext())));

        // then
        assertThat(completionContext.get(5, TimeUnit.SECONDS)).isSameAs(context);
    }

    @Test
    public void putShouldWriteValueWithTtlRoundedUpToSeconds() {
        // given
        doAnswer(invocation -> {
            invocation.<WriteListener>getArgument(1).onSuccess(invocation.getArgument(3));
            return null;
        }).when(client).put(any(), any(WriteListener.class), any(WritePolicy.class), any(Key.class), any(Bin.class));

        // when
        final Future<Void> result = target.put("key", "value", 1_500L);

        // then
        assertThat(result.succeeded()).isTrue();
        final ArgumentCaptor<WritePolicy> policy = ArgumentCaptor.forClass(WritePolicy.class);
        final ArgumentCaptor<Bin> bin = ArgumentCaptor.forClass(Bin.class);
        verify(client).put(any(), any(WriteListener.class), policy.capture(), any(Key.class), bin.capture());
        assertThat(policy.getValue().expiration).isEqualTo(2);
        assertThat(bin.getValue().name).isEqualTo("v");
        assertThat(bin.getValue().value.toString()).isEqualTo("value");
    }

    @Test
    public void putShouldFailWhenAerospikeRejectsTheWrite() {
        // given
        doAnswer(invocation -> {
            invocation.<WriteListener>getArgument(1).onFailure(new AerospikeException(ResultCode.FAIL_FORBIDDEN));
            return null;
        }).when(client).put(any(), any(WriteListener.class), any(WritePolicy.class), any(Key.class), any(Bin.class));

        // when and then
        assertThat(target.put("key", "value", 1_000L).failed()).isTrue();
    }

    @Test
    public void deleteShouldSucceedWhenRecordDidNotExist() {
        // given
        doAnswer(invocation -> {
            invocation.<DeleteListener>getArgument(1).onSuccess(invocation.getArgument(3), false);
            return null;
        }).when(client).delete(any(), any(DeleteListener.class), any(WritePolicy.class), any(Key.class));

        // when and then
        assertThat(target.delete("key").succeeded()).isTrue();
    }

    @Test
    public void expirationSecondsShouldReturnOneSecondWhenTtlIsBelowOneSecond() {
        // when and then
        assertThat(AerospikeIdentityStore.expirationSeconds(1L)).isEqualTo(1);
    }

    @Test
    public void expirationSecondsShouldReturnOneSecondWhenTtlIsZero() {
        // when and then
        assertThat(AerospikeIdentityStore.expirationSeconds(0L)).isEqualTo(1);
    }

    @Test
    public void expirationSecondsShouldReturnWholeSeconds() {
        // when and then
        assertThat(AerospikeIdentityStore.expirationSeconds(60_000L)).isEqualTo(60);
    }

    @Test
    public void closeShouldCloseClientAndKeepVertxEventLoopsRunning() {
        // when
        target.close();

        // then
        verify(client).close();
        assertThat(((VertxInternal) vertx).nettyEventLoopGroup().isShuttingDown()).isFalse();
    }
}
