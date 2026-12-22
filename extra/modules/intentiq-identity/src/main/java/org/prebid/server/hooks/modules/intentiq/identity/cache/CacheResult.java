package org.prebid.server.hooks.modules.intentiq.identity.cache;

import com.iab.openrtb.request.Eid;

import java.util.Collections;
import java.util.List;

public record CacheResult(State state,
                          List<Eid> eids,
                          String abTestUuid,
                          Long terminationCause,
                          KeyType keyType,
                          Layer layer) {

    public enum State {
        HIT,
        NEGATIVE,
        IN_PROGRESS,
        MISS
    }

    public enum Layer {
        L1,
        L2
    }

    private static final CacheResult MISS = new CacheResult(
            State.MISS, Collections.emptyList(), null, null, null, null);

    public static CacheResult hit(List<Eid> eids,
                                  String abTestUuid,
                                  Long terminationCause,
                                  KeyType keyType,
                                  Layer layer) {

        return new CacheResult(State.HIT, eids, abTestUuid, terminationCause, keyType, layer);
    }

    public static CacheResult negative(String abTestUuid, Long terminationCause, KeyType keyType, Layer layer) {
        return new CacheResult(
                State.NEGATIVE, Collections.emptyList(), abTestUuid, terminationCause, keyType, layer);
    }

    public static CacheResult inProgress(KeyType keyType, Layer layer) {
        return new CacheResult(State.IN_PROGRESS, Collections.emptyList(), null, null, keyType, layer);
    }

    public static CacheResult miss() {
        return MISS;
    }
}
