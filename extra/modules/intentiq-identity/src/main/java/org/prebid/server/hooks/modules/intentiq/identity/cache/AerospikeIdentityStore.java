package org.prebid.server.hooks.modules.intentiq.identity.cache;

import com.aerospike.client.AerospikeException;
import com.aerospike.client.Bin;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.Key;
import com.aerospike.client.Record;
import com.aerospike.client.async.EventLoop;
import com.aerospike.client.async.NettyEventLoops;
import com.aerospike.client.listener.DeleteListener;
import com.aerospike.client.listener.RecordListener;
import com.aerospike.client.listener.WriteListener;
import com.aerospike.client.policy.Policy;
import com.aerospike.client.policy.WritePolicy;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.internal.ContextInternal;

import java.util.Objects;

public class AerospikeIdentityStore implements IdentityStore, AutoCloseable {

    private static final String VALUE_BIN = "v";

    private final IAerospikeClient client;
    private final NettyEventLoops eventLoops;
    private final Vertx vertx;
    private final String namespace;
    private final String set;
    private final Policy readPolicy;
    private final WritePolicy deletePolicy;
    private final int timeoutMs;

    public AerospikeIdentityStore(IAerospikeClient client,
                                  NettyEventLoops eventLoops,
                                  Vertx vertx,
                                  String namespace,
                                  String set,
                                  int timeoutMs) {

        this.client = Objects.requireNonNull(client);
        this.eventLoops = Objects.requireNonNull(eventLoops);
        this.vertx = Objects.requireNonNull(vertx);
        this.namespace = Objects.requireNonNull(namespace);
        this.set = Objects.requireNonNull(set);
        this.timeoutMs = timeoutMs;
        this.readPolicy = new Policy();
        this.readPolicy.setTimeout(timeoutMs);
        this.deletePolicy = writePolicy(timeoutMs, 0);
    }

    private static WritePolicy writePolicy(int timeoutMs, int expirationSeconds) {
        final WritePolicy policy = new WritePolicy();
        policy.setTimeout(timeoutMs);
        policy.expiration = expirationSeconds;
        return policy;
    }

    @Override
    public Future<String> get(String key) {
        final ContextInternal context = (ContextInternal) vertx.getOrCreateContext();
        final Promise<String> promise = context.promise();
        try {
            client.get(eventLoop(context), new RecordListener() {

                @Override
                public void onSuccess(Key aerospikeKey, Record record) {
                    final Object value = record != null ? record.getValue(VALUE_BIN) : null;
                    promise.complete(value != null ? value.toString() : null);
                }

                @Override
                public void onFailure(AerospikeException exception) {
                    promise.fail(exception);
                }
            }, readPolicy, key(key), VALUE_BIN);
        } catch (AerospikeException e) {
            promise.fail(e);
        }
        return promise.future();
    }

    private EventLoop eventLoop(ContextInternal context) {
        return eventLoops.get(context.nettyEventLoop());
    }

    private Key key(String key) {
        return new Key(namespace, set, key);
    }

    @Override
    public Future<Void> put(String key, String value, long ttlMs) {
        final ContextInternal context = (ContextInternal) vertx.getOrCreateContext();
        final Promise<Void> promise = context.promise();
        try {
            client.put(eventLoop(context), new WriteListener() {

                @Override
                public void onSuccess(Key aerospikeKey) {
                    promise.complete();
                }

                @Override
                public void onFailure(AerospikeException exception) {
                    promise.fail(exception);
                }
            }, writePolicy(timeoutMs, expirationSeconds(ttlMs)), key(key), new Bin(VALUE_BIN, value));
        } catch (AerospikeException e) {
            promise.fail(e);
        }
        return promise.future();
    }

    static int expirationSeconds(long ttlMs) {
        return Math.clamp(Math.ceilDiv(ttlMs, 1000L), 1, Integer.MAX_VALUE);
    }

    @Override
    public Future<Void> delete(String key) {
        final ContextInternal context = (ContextInternal) vertx.getOrCreateContext();
        final Promise<Void> promise = context.promise();
        try {
            client.delete(eventLoop(context), new DeleteListener() {

                @Override
                public void onSuccess(Key aerospikeKey, boolean existed) {
                    promise.complete();
                }

                @Override
                public void onFailure(AerospikeException exception) {
                    promise.fail(exception);
                }
            }, deletePolicy, key(key));
        } catch (AerospikeException e) {
            promise.fail(e);
        }
        return promise.future();
    }

    @Override
    public void close() {
        client.close();
    }
}
