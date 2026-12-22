package org.prebid.server.hooks.modules.intentiq.identity.cache;

import io.vertx.core.Future;
import io.vertx.core.Vertx;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.log.Logger;
import org.prebid.server.log.LoggerFactory;
import org.prebid.server.vertx.Initializable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

public class RedisStatsReporter implements Initializable {

    private static final Logger logger = LoggerFactory.getLogger(RedisStatsReporter.class);

    private final RedisIdentityStore store;
    private final Vertx vertx;
    private final long pollIntervalMs;
    private final AtomicLong size = new AtomicLong();
    private final AtomicLong evictions = new AtomicLong();

    public RedisStatsReporter(RedisIdentityStore store,
                              Vertx vertx,
                              IntentiqIdentityMetrics metrics,
                              long pollIntervalMs) {

        this.store = Objects.requireNonNull(store);
        this.vertx = Objects.requireNonNull(vertx);
        this.pollIntervalMs = pollIntervalMs;
        metrics.registerL2Gauges(size::get, evictions::get);
    }

    @Override
    public Future<Void> initialize() {
        poll();
        vertx.setPeriodic(pollIntervalMs, id -> poll());
        return Future.succeededFuture();
    }

    private void poll() {
        store.dbSize()
                .onSuccess(size::set)
                .onFailure(t -> logger.warn("IntentIQ identity L2 DBSIZE poll failed", t));
        store.evictedKeys()
                .onSuccess(evictions::set)
                .onFailure(t -> logger.warn("IntentIQ identity L2 evicted_keys poll failed", t));
    }
}
