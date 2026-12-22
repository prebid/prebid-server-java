package org.prebid.server.hooks.modules.intentiq.identity.cache;

public record CacheTtlPolicy(long defaultTtlMs,
                             long firstPartyCeilingMs,
                             long thirdPartyCeilingMs,
                             long deviceCeilingMs,
                             long negativeTtlMs,
                             long inProgressTtlMs) {

    public long ceilingFor(KeyType type) {
        return switch (type) {
            case FIRST_PARTY -> firstPartyCeilingMs;
            case THIRD_PARTY -> thirdPartyCeilingMs;
            case DEVICE -> deviceCeilingMs;
        };
    }

    public long effectiveTtlMs(KeyType type, long cttlMs) {
        final long base = cttlMs > 0 ? cttlMs : defaultTtlMs;
        return Math.min(base, ceilingFor(type));
    }

    public long negativeTtlMs(long cttlMs) {
        return cttlMs > 0 ? Math.min(cttlMs, firstPartyCeilingMs) : negativeTtlMs;
    }
}
