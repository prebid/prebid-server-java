package org.prebid.server.hooks.modules.intentiq.identity.metric;

import com.codahale.metrics.Gauge;
import com.codahale.metrics.MetricRegistry;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.hooks.modules.intentiq.identity.v1.IntentiqIdentityModule;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public class IntentiqIdentityMetrics {

    private static final String PREFIX = "modules.module." + IntentiqIdentityModule.CODE + ".custom.";

    private final MetricRegistry metricRegistry;

    public IntentiqIdentityMetrics(MetricRegistry metricRegistry) {
        this.metricRegistry = Objects.requireNonNull(metricRegistry);
    }

    protected IntentiqIdentityMetrics() {
        this.metricRegistry = null;
    }

    public void cacheHit(String layer, String keyType, String dpi) {
        inc("cache." + layer + ".hit." + keyType, dpi);
    }

    public void cacheMiss(String keyType, String dpi) {
        inc("cache.miss." + keyType, dpi);
    }

    public void cacheNegativeHit(String layer, String keyType, String dpi) {
        inc("cache." + layer + ".negative.hit." + keyType, dpi);
    }

    public void cacheInProgress(String layer, String keyType, String dpi) {
        inc("cache." + layer + ".in_progress." + keyType, dpi);
    }

    public void inFlightJoined(String dpi) {
        inc("cache.in_flight.joined", dpi);
    }

    public void apiSuccess(String dpi) {
        inc("api.success", dpi);
    }

    public void apiError(String dpi) {
        inc("api.error", dpi);
    }

    public void enriched(String dpi) {
        inc("enriched", dpi);
    }

    public void eidsNone(String dpi) {
        inc("eids.none", dpi);
    }

    public void skipNoEndpoint(String dpi) {
        inc("skip.no_endpoint", dpi);
    }

    public void skipNoPartner(String dpi) {
        inc("skip.no_partner", dpi);
    }

    public void skipNoConsent(String dpi) {
        inc("skip.no_consent", dpi);
    }

    public void partnerNotAllowed() {
        inc("partner.not_allowed", null);
    }

    public void skipActivity(String dpi) {
        inc("skip.activity", dpi);
    }

    public void skipCoppa(String dpi) {
        inc("skip.coppa", dpi);
    }

    public void terminationCause(long tc, String dpi) {
        if (tc >= 0 && tc < 200) {
            inc("tc." + tc, dpi);
        }
    }

    public void apiLatency(long timeNanos, String dpi) {
        time("api.latency", dpi, timeNanos);
    }

    public void flowLatency(long timeNanos, String dpi) {
        time("flow.latency", dpi, timeNanos);
    }

    public void impressionReported(String dpi) {
        inc("impression.reported", dpi);
    }

    public void impressionError(String dpi) {
        inc("impression.error", dpi);
    }

    public void l1GetError() {
        inc("l1.get.error", null);
    }

    public void l1PutError() {
        inc("l1.put.error", null);
    }

    public void l2GetLatency(long timeNanos) {
        time("l2.get.latency", null, timeNanos);
    }

    public void l2PutLatency(long timeNanos) {
        time("l2.put.latency", null, timeNanos);
    }

    public void l2GetError() {
        inc("l2.get.error", null);
    }

    public void l2PutError() {
        inc("l2.put.error", null);
    }

    public void registerL1Gauges(LongSupplier size, LongSupplier evictions) {
        gauge("l1.size", size);
        gauge("l1.eviction", evictions);
    }

    public void registerL2Gauges(LongSupplier size, LongSupplier evictions) {
        gauge("l2.size", size);
        gauge("l2.eviction", evictions);
    }

    public void pushSuccess() {
        inc("push.success", null);
    }

    public void pushError() {
        inc("push.error", null);
    }

    public void pushSkipped() {
        inc("push.skipped", null);
    }

    protected void inc(String name, String dpi) {
        metricRegistry.counter(withDpi(name, dpi)).inc();
    }

    protected void time(String name, String dpi, long timeNanos) {
        metricRegistry.timer(withDpi(name, dpi)).update(timeNanos, TimeUnit.NANOSECONDS);
    }

    protected void gauge(String name, LongSupplier supplier) {
        metricRegistry.gauge(withDpi(name, null), () -> (Gauge<Long>) supplier::getAsLong);
    }

    private static String withDpi(String name, String dpi) {
        final String full = PREFIX + name;
        return StringUtils.isNotBlank(dpi) ? full + "_" + dpi : full;
    }
}
