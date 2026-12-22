package org.prebid.server.hooks.modules.intentiq.identity.cache;

import com.codahale.metrics.MetricRegistry;
import com.iab.openrtb.request.Eid;
import com.iab.openrtb.request.Uid;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.json.ObjectMapperProvider;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class IdentityCacheTest {

    private static final JacksonMapper MAPPER = new JacksonMapper(ObjectMapperProvider.mapper());

    private static final CacheTtlPolicy POLICY =
            new CacheTtlPolicy(43_200_000L, 86_400_000L, 43_200_000L, 3_600_000L, 120_000L, 60_000L);

    private static final CacheKey IIQ = new CacheKey("iiq:uid-1", KeyType.THIRD_PARTY);
    private static final CacheKey PUBCID = new CacheKey("pubcid:p1", KeyType.FIRST_PARTY);
    private static final CacheKey DEV = new CacheKey("dev:ifa_ua_ip", KeyType.DEVICE);

    @Mock
    private IdentityStore store;

    private IdentityCache target;
    private MetricRegistry metricRegistry;

    private final List<Eid> eids = singletonList(Eid.builder()
            .source("intentiq.com")
            .uids(singletonList(Uid.builder().id("uid-1").build()))
            .build());

    @BeforeEach
    public void setUp() {
        metricRegistry = new MetricRegistry();
        target = new IdentityCache(100L, POLICY, store, MAPPER, new IntentiqIdentityMetrics(metricRegistry), 30L);
    }

    @Test
    public void getShouldReturnFromLocalCacheWithoutQueryingStoreAfterPut() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        target.put(List.of(IIQ), eids, null, null, 1000L);

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        assertThat(result.eids()).isEqualTo(eids);
        verify(store, never()).get(any());
    }

    @Test
    public void putShouldRefreshExpiryWhenSameKeyWrittenAgain() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        target.put(List.of(IIQ), eids, null, null, 1000L);

        // when
        target.put(List.of(IIQ), eids, null, null, 5000L);

        // then
        final CacheResult result = target.get(List.of(IIQ)).result();
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        assertThat(result.eids()).isEqualTo(eids);
    }

    @Test
    public void putShouldWriteToStoreWithEffectiveTtlFromCttl() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.put(List.of(IIQ), eids, null, null, 1000L);

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(1000L));
    }

    @Test
    public void putShouldUseDefaultTtlWhenCttlIsNotPositive() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.put(List.of(IIQ), eids, null, null, 0L);

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(43_200_000L));
    }

    @Test
    public void putShouldCapCttlAtPerTypeCeiling() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.put(List.of(DEV), eids, null, null, 999_999_999L);

        // then
        verify(store).put(eq("dev:ifa_ua_ip"), any(), eq(3_600_000L));
    }

    @Test
    public void putShouldWriteEntryUnderEveryKey() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.put(List.of(IIQ, PUBCID), eids, null, null, 1000L);

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(1000L));
        verify(store).put(eq("pubcid:p1"), any(), eq(1000L));
    }

    @Test
    public void getShouldReturnMissOnFullMiss() {
        // given
        when(store.get(any())).thenReturn(Future.succeededFuture(null));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.MISS);
        verify(store).get("iiq:uid-1");
    }

    @Test
    public void getShouldReturnMissForEmptyKeys() {
        // when
        final CacheResult result = target.get(List.of()).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.MISS);
        verify(store, never()).get(any());
    }

    @Test
    public void getShouldFallOpenToMissWhenStoreFails() {
        // given
        when(store.get(any())).thenReturn(Future.failedFuture(new RuntimeException("down")));

        // when
        final Future<CacheResult> future = target.get(List.of(IIQ));

        // then
        assertThat(future.succeeded()).isTrue();
        assertThat(future.result().state()).isEqualTo(CacheResult.State.MISS);
    }

    @Test
    public void getShouldReturnHitFromStoreWhenPresentAndNotExpired() {
        // given
        when(store.get("iiq:uid-1"))
                .thenReturn(Future.succeededFuture(positiveEntry(System.currentTimeMillis() + 60_000L)));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        assertThat(result.eids()).isEqualTo(eids);
    }

    @Test
    public void getShouldReturnMissWhenStoreEntryIsExpired() {
        // given
        when(store.get(any())).thenReturn(Future.succeededFuture(positiveEntry(System.currentTimeMillis() - 1L)));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.MISS);
    }

    @Test
    public void getShouldPromoteStoreHitToLocalCacheAndNotQueryStoreAgain() {
        // given
        when(store.get("iiq:uid-1"))
                .thenReturn(Future.succeededFuture(positiveEntry(System.currentTimeMillis() + 60_000L)));
        target.get(List.of(IIQ)).result();

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.eids()).isEqualTo(eids);
        verify(store).get("iiq:uid-1");
    }

    @Test
    public void getShouldReturnHighestPriorityHitAndBackfillMissedKeys() {
        // given
        lenient().when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        when(store.get("iiq:uid-1")).thenReturn(Future.succeededFuture(null));
        when(store.get("pubcid:p1"))
                .thenReturn(Future.succeededFuture(positiveEntry(System.currentTimeMillis() + 60_000L)));

        // when
        final CacheResult result = target.get(List.of(IIQ, PUBCID)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        assertThat(result.eids()).isEqualTo(eids);
        verify(store).put(eq("iiq:uid-1"), any(), anyLong());
    }

    @Test
    public void getShouldBackfillFromLocalHitUnderOtherKeys() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        target.put(List.of(IIQ), eids, null, null, 60_000L);

        // when
        final CacheResult result = target.get(List.of(IIQ, PUBCID)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        verify(store).put(eq("pubcid:p1"), any(), anyLong());
    }

    @Test
    public void putNegativeShouldYieldNegativeResultWithoutQueryingStore() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        target.putNegative(List.of(IIQ), null, null, 0L);

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.NEGATIVE);
        verify(store, never()).get(any());
    }

    @Test
    public void putNegativeShouldWriteSentinelUnderAllKeysWithDefaultTtlWhenCttlAbsent() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.putNegative(List.of(IIQ, PUBCID), null, null, 0L);

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(120_000L));
        verify(store).put(eq("pubcid:p1"), any(), eq(120_000L));
    }

    @Test
    public void putNegativeShouldHonorResponseCttlAsSuppressionTtl() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.putNegative(List.of(IIQ), null, null, 600_000L);

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(600_000L));
    }

    @Test
    public void putNegativeShouldCapResponseCttlAtFirstPartyCeiling() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.putNegative(List.of(IIQ), null, null, 999_999_999_999L);

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(86_400_000L));
    }

    @Test
    public void getShouldReturnNegativeFromStoreSentinel() {
        // given
        when(store.get("iiq:uid-1"))
                .thenReturn(Future.succeededFuture(negativeEntry(System.currentTimeMillis() + 60_000L)));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.NEGATIVE);
    }

    @Test
    public void putShouldStoreLocallyEvenWhenStorePutFails() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.failedFuture(new RuntimeException("down")));

        // when
        target.put(List.of(IIQ), eids, null, null, 1000L);

        // then
        assertThat(target.get(List.of(IIQ)).result().eids()).isEqualTo(eids);
        verify(store, never()).get(any());
    }

    @Test
    public void putInProgressShouldWriteSentinelUnderAllKeysWithInProgressTtl() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.putInProgress(List.of(IIQ, PUBCID));

        // then
        verify(store).put(eq("iiq:uid-1"), any(), eq(60_000L));
        verify(store).put(eq("pubcid:p1"), any(), eq(60_000L));
    }

    @Test
    public void getShouldReturnInProgressAfterPutInProgress() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        target.putInProgress(List.of(IIQ));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.IN_PROGRESS);
        assertThat(result.eids()).isEmpty();
        verify(store, never()).get(any());
    }

    @Test
    public void getShouldReturnInProgressFromStoreSentinel() {
        // given
        when(store.get("iiq:uid-1"))
                .thenReturn(Future.succeededFuture(inProgressEntry(System.currentTimeMillis() + 60_000L)));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.IN_PROGRESS);
    }

    @Test
    public void getShouldPreferResolvedHitOverInProgressMarker() {
        // given
        lenient().when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        when(store.get("iiq:uid-1"))
                .thenReturn(Future.succeededFuture(inProgressEntry(System.currentTimeMillis() + 60_000L)));
        when(store.get("pubcid:p1"))
                .thenReturn(Future.succeededFuture(positiveEntry(System.currentTimeMillis() + 60_000L)));

        // when
        final CacheResult result = target.get(List.of(IIQ, PUBCID)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        assertThat(result.eids()).isEqualTo(eids);
    }

    @Test
    public void getShouldRecordStoreGetErrorAndLatencyWhenL2GetFails() {
        // given
        when(store.get(any())).thenReturn(Future.failedFuture(new RuntimeException("down")));

        // when
        target.get(List.of(IIQ)).result();

        // then
        assertThat(counter("l2.get.error")).isEqualTo(1);
        assertThat(timerCount("l2.get.latency")).isEqualTo(1);
    }

    @Test
    public void putShouldRecordStorePutErrorAndLatencyWhenL2PutFails() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.failedFuture(new RuntimeException("down")));

        // when
        target.put(List.of(IIQ), eids, null, null, 1000L);

        // then
        assertThat(counter("l2.put.error")).isEqualTo(1);
        assertThat(timerCount("l2.put.latency")).isEqualTo(1);
    }

    @Test
    public void shouldExposeL1SizeGaugeReflectingCachedEntries() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());

        // when
        target.put(List.of(IIQ), eids, null, null, 60_000L);

        // then
        assertThat(gauge("l1.size")).isEqualTo(1L);
        assertThat(metricRegistry.getGauges()).containsKey(metricName("l1.eviction"));
    }

    @Test
    public void hitShouldCarryAbTestUuidAndTerminationCauseOfTheCachedResponse() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        target.put(List.of(IIQ), eids, "S2S_ab", 0L, 60_000L);

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.HIT);
        assertThat(result.abTestUuid()).isEqualTo("S2S_ab");
        assertThat(result.terminationCause()).isEqualTo(0L);
    }

    @Test
    public void storeHitShouldCarryAbTestUuidAndTerminationCause() {
        // given
        lenient().when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        when(store.get("iiq:uid-1")).thenReturn(Future.succeededFuture(MAPPER.encodeToString(
                IdentityCache.CacheEntry.builder()
                        .eids(Collections.emptyList())
                        .negative(true)
                        .exp(System.currentTimeMillis() + 60_000L)
                        .abTestUuid("S2S_neg")
                        .tc(41L)
                        .build())));

        // when
        final CacheResult result = target.get(List.of(IIQ)).result();

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.NEGATIVE);
        assertThat(result.abTestUuid()).isEqualTo("S2S_neg");
        assertThat(result.terminationCause()).isEqualTo(41L);
    }

    @Test
    public void clearInProgressShouldDropMarkerFromBothLayers() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        when(store.delete(any())).thenReturn(Future.succeededFuture());
        when(store.get(any())).thenReturn(Future.succeededFuture(null));
        target.putInProgress(List.of(IIQ, PUBCID));

        // when
        target.clearInProgress(List.of(IIQ, PUBCID));

        // then
        assertThat(target.get(List.of(IIQ, PUBCID)).result().state()).isEqualTo(CacheResult.State.MISS);
        verify(store).delete("iiq:uid-1");
        verify(store).delete("pubcid:p1");
    }

    @Test
    public void clearInProgressShouldKeepResolvedLocalEntry() {
        // given
        when(store.put(any(), any(), anyLong())).thenReturn(Future.succeededFuture());
        when(store.delete(any())).thenReturn(Future.succeededFuture());
        target.put(List.of(IIQ), eids, null, null, 60_000L);

        // when
        target.clearInProgress(List.of(IIQ));

        // then
        assertThat(target.get(List.of(IIQ)).result().state()).isEqualTo(CacheResult.State.HIT);
    }

    @Test
    public void getShouldTreatHungStoreAsMissAfterL2Timeout() throws Exception {
        // given
        when(store.get(any())).thenReturn(Promise.<String>promise().future());

        // when
        final CacheResult result = target.get(List.of(IIQ)).toCompletionStage().toCompletableFuture()
                .get(2, TimeUnit.SECONDS);

        // then
        assertThat(result.state()).isEqualTo(CacheResult.State.MISS);
        assertThat(counter("l2.get.error")).isEqualTo(1);
    }

    private long counter(String name) {
        return metricRegistry.counter(metricName(name)).getCount();
    }

    private long timerCount(String name) {
        return metricRegistry.timer(metricName(name)).getCount();
    }

    private Object gauge(String name) {
        return metricRegistry.getGauges().get(metricName(name)).getValue();
    }

    private static String metricName(String name) {
        return "modules.module.intentiq-identity.custom." + name;
    }

    private String positiveEntry(long exp) {
        return MAPPER.encodeToString(IdentityCache.CacheEntry.builder().eids(eids).exp(exp).build());
    }

    private String negativeEntry(long exp) {
        return MAPPER.encodeToString(IdentityCache.CacheEntry.builder()
                .eids(Collections.emptyList())
                .negative(true)
                .exp(exp)
                .build());
    }

    private String inProgressEntry(long exp) {
        return MAPPER.encodeToString(IdentityCache.CacheEntry.builder()
                .eids(Collections.emptyList())
                .inProgress(true)
                .exp(exp)
                .build());
    }
}
