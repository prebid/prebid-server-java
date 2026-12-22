package org.prebid.server.hooks.modules.intentiq.identity.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.iab.openrtb.request.Eid;
import io.vertx.core.CompositeFuture;
import io.vertx.core.Future;
import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.NonNull;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.log.ConditionalLogger;
import org.prebid.server.log.Logger;
import org.prebid.server.log.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public class IdentityCache {

    private static final Logger logger = LoggerFactory.getLogger(IdentityCache.class);
    private static final ConditionalLogger conditionalLogger = new ConditionalLogger(logger);
    private static final double LOG_SAMPLING_RATE = 0.01;

    private final Cache<String, CacheEntry> local;
    private final IdentityStore store;
    private final JacksonMapper mapper;
    private final CacheTtlPolicy ttlPolicy;
    private final IntentiqIdentityMetrics metrics;
    private final long l2TimeoutMs;

    public IdentityCache(long maxSize,
                         CacheTtlPolicy ttlPolicy,
                         IdentityStore store,
                         JacksonMapper mapper,
                         IntentiqIdentityMetrics metrics,
                         long l2TimeoutMs) {

        this.local = Caffeine.newBuilder()
                .maximumSize(maxSize)
                .expireAfter(new CacheEntryExpiry())
                .recordStats()
                .build();
        this.ttlPolicy = Objects.requireNonNull(ttlPolicy);
        this.store = Objects.requireNonNull(store);
        this.mapper = Objects.requireNonNull(mapper);
        this.metrics = Objects.requireNonNull(metrics);
        this.l2TimeoutMs = l2TimeoutMs;
        metrics.registerL1Gauges(local::estimatedSize, () -> local.stats().evictionCount());
    }

    public Future<CacheResult> get(List<CacheKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Future.succeededFuture(CacheResult.miss());
        }

        KeyType inProgressType = null;
        for (int i = 0; i < keys.size(); i++) {
            final CacheEntry entry = l1Get(keys.get(i).key());
            if (entry == null) {
                continue;
            }
            if (entry.isInProgress()) {
                if (inProgressType == null) {
                    inProgressType = keys.get(i).type();
                }
                continue;
            }
            backfill(keys, i, entry);
            return Future.succeededFuture(toResult(entry, keys.get(i).type(), CacheResult.Layer.L1));
        }
        if (inProgressType != null) {
            return Future.succeededFuture(CacheResult.inProgress(inProgressType, CacheResult.Layer.L1));
        }

        return l2GetAll(keys).map(entries -> {
            KeyType l2InProgressType = null;
            for (int i = 0; i < entries.size(); i++) {
                final CacheEntry entry = entries.get(i);
                if (entry == null) {
                    continue;
                }
                if (entry.isInProgress()) {
                    if (l2InProgressType == null) {
                        l1Put(keys.get(i).key(), entry);
                        l2InProgressType = keys.get(i).type();
                    }
                    continue;
                }
                l1Put(keys.get(i).key(), entry);
                backfill(keys, i, entry);
                return toResult(entry, keys.get(i).type(), CacheResult.Layer.L2);
            }
            return l2InProgressType != null
                    ? CacheResult.inProgress(l2InProgressType, CacheResult.Layer.L2)
                    : CacheResult.miss();
        });
    }

    private CacheEntry l1Get(String key) {
        try {
            return local.getIfPresent(key);
        } catch (RuntimeException e) {
            metrics.l1GetError();
            logger.warn("IntentIQ identity cache L1 GET failed", e);
            return null;
        }
    }

    private void backfill(List<CacheKey> keys, int hitIndex, CacheEntry hit) {
        final long remaining = hit.getExp() - System.currentTimeMillis();
        if (remaining <= 0) {
            return;
        }

        for (int i = 0; i < keys.size(); i++) {
            if (i == hitIndex) {
                continue;
            }
            final CacheKey key = keys.get(i);
            if (l1Get(key.key()) != null) {
                continue;
            }
            final long ttl = Math.min(remaining, ttlPolicy.ceilingFor(key.type()));
            writeBoth(key.key(), hit.toBuilder().exp(System.currentTimeMillis() + ttl).build(), ttl);
        }
    }

    private void writeBoth(String key, CacheEntry entry, long ttlMs) {
        l1Put(key, entry);
        final long startNanos = System.nanoTime();
        store.put(key, mapper.encodeToString(entry), ttlMs)
                .onComplete(ignored -> metrics.l2PutLatency(System.nanoTime() - startNanos))
                .onFailure(throwable -> {
                    metrics.l2PutError();
                    conditionalLogger.warn("IntentIQ identity cache L2 PUT failed: " + throwable.getMessage(),
                            LOG_SAMPLING_RATE);
                });
    }

    private void l1Put(String key, CacheEntry entry) {
        try {
            local.put(key, entry);
        } catch (RuntimeException e) {
            metrics.l1PutError();
            logger.warn("IntentIQ identity cache L1 PUT failed", e);
        }
    }

    private static CacheResult toResult(CacheEntry entry, KeyType keyType, CacheResult.Layer layer) {
        if (entry.isInProgress()) {
            return CacheResult.inProgress(keyType, layer);
        }
        return entry.isNegative()
                ? CacheResult.negative(entry.getAbTestUuid(), entry.getTc(), keyType, layer)
                : CacheResult.hit(entry.getEids(), entry.getAbTestUuid(), entry.getTc(), keyType, layer);
    }

    private Future<List<CacheEntry>> l2GetAll(List<CacheKey> keys) {
        final List<Future<CacheEntry>> futures = new ArrayList<>();
        for (CacheKey key : keys) {
            final long startNanos = System.nanoTime();
            futures.add(store.get(key.key())
                    .timeout(l2TimeoutMs, TimeUnit.MILLISECONDS)
                    .onComplete(ignored -> metrics.l2GetLatency(System.nanoTime() - startNanos))
                    .map(this::decodeValid)
                    .otherwise(throwable -> {
                        metrics.l2GetError();
                        conditionalLogger.warn("IntentIQ identity cache L2 GET failed: " + throwable.getMessage(),
                                LOG_SAMPLING_RATE);
                        return null;
                    }));
        }
        return Future.join(futures).map(CompositeFuture::list);
    }

    private CacheEntry decodeValid(String value) {
        if (value == null) {
            return null;
        }
        final CacheEntry entry = mapper.decodeValue(value, CacheEntry.class);
        if (entry == null || entry.getExp() <= System.currentTimeMillis()) {
            return null;
        }
        return entry;
    }

    public void put(List<CacheKey> keys, List<Eid> eids, String abTestUuid, Long terminationCause, long cttlMs) {
        for (CacheKey key : keys) {
            final long ttl = ttlPolicy.effectiveTtlMs(key.type(), cttlMs);
            final CacheEntry entry = CacheEntry.builder()
                    .eids(eids)
                    .exp(System.currentTimeMillis() + ttl)
                    .abTestUuid(abTestUuid)
                    .tc(terminationCause)
                    .build();
            writeBoth(key.key(), entry, ttl);
        }
    }

    public void putNegative(List<CacheKey> keys, String abTestUuid, Long terminationCause, long cttlMs) {
        final long ttl = ttlPolicy.negativeTtlMs(cttlMs);
        for (CacheKey key : keys) {
            final CacheEntry entry = CacheEntry.builder()
                    .eids(Collections.emptyList())
                    .negative(true)
                    .exp(System.currentTimeMillis() + ttl)
                    .abTestUuid(abTestUuid)
                    .tc(terminationCause)
                    .build();
            writeBoth(key.key(), entry, ttl);
        }
    }

    public void putInProgress(List<CacheKey> keys) {
        final long ttl = ttlPolicy.inProgressTtlMs();
        for (CacheKey key : keys) {
            final CacheEntry entry = CacheEntry.builder()
                    .eids(Collections.emptyList())
                    .inProgress(true)
                    .exp(System.currentTimeMillis() + ttl)
                    .build();
            writeBoth(key.key(), entry, ttl);
        }
    }

    public void clearInProgress(List<CacheKey> keys) {
        for (CacheKey key : keys) {
            final CacheEntry entry = l1Get(key.key());
            if (entry != null && entry.isInProgress()) {
                local.invalidate(key.key());
            }
            store.delete(key.key()).onFailure(throwable -> {
                metrics.l2PutError();
                conditionalLogger.warn("IntentIQ identity cache L2 DELETE failed: " + throwable.getMessage(),
                        LOG_SAMPLING_RATE);
            });
        }
    }

    @Builder(toBuilder = true)
    @Value
    static class CacheEntry {

        List<Eid> eids;

        boolean negative;

        boolean inProgress;

        long exp;

        String abTestUuid;

        Long tc;
    }

    private static class CacheEntryExpiry implements Expiry<String, CacheEntry> {

        @Override
        public long expireAfterCreate(@NonNull String key, @NonNull CacheEntry value, long currentTime) {
            return remainingNanos(value);
        }

        @Override
        public long expireAfterUpdate(@NonNull String key, @NonNull CacheEntry value,
                                      long currentTime, long currentDuration) {

            return remainingNanos(value);
        }

        @Override
        public long expireAfterRead(@NonNull String key, @NonNull CacheEntry value,
                                    long currentTime, long currentDuration) {

            return currentDuration;
        }

        private static long remainingNanos(CacheEntry value) {
            return Math.max(0, value.getExp() - System.currentTimeMillis()) * 1_000_000L;
        }
    }
}
