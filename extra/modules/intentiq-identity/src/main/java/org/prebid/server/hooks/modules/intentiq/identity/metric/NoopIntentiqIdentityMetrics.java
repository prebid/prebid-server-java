package org.prebid.server.hooks.modules.intentiq.identity.metric;

import java.util.function.LongSupplier;

public class NoopIntentiqIdentityMetrics extends IntentiqIdentityMetrics {

    @Override
    protected void inc(String name, String dpi) {
    }

    @Override
    protected void time(String name, String dpi, long timeNanos) {
    }

    @Override
    protected void gauge(String name, LongSupplier supplier) {
    }
}
