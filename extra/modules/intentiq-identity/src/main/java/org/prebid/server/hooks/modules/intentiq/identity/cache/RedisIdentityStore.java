package org.prebid.server.hooks.modules.intentiq.identity.cache;

import io.vertx.core.Future;
import io.vertx.redis.client.RedisAPI;
import io.vertx.redis.client.Response;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class RedisIdentityStore implements IdentityStore {

    private static final String EVICTED_KEYS_FIELD = "evicted_keys:";

    private final RedisAPI redis;

    public RedisIdentityStore(RedisAPI redis) {
        this.redis = Objects.requireNonNull(redis);
    }

    @Override
    public Future<String> get(String key) {
        return redis.get(key).map(response -> response != null ? response.toString() : null);
    }

    @Override
    public Future<Void> put(String key, String value, long ttlMs) {
        return redis.set(List.of(key, value, "PX", Long.toString(ttlMs))).mapEmpty();
    }

    @Override
    public Future<Void> delete(String key) {
        return redis.del(Collections.singletonList(key)).mapEmpty();
    }

    public Future<Long> dbSize() {
        return redis.dbsize().map(response -> response != null ? response.toLong() : 0L);
    }

    public Future<Long> evictedKeys() {
        return redis.info(Collections.singletonList("stats")).map(RedisIdentityStore::parseEvictedKeys);
    }

    private static Long parseEvictedKeys(Response response) {
        if (response == null) {
            return 0L;
        }
        for (final String line : response.toString().split("\\r?\\n")) {
            if (line.startsWith(EVICTED_KEYS_FIELD)) {
                try {
                    return Long.parseLong(line.substring(EVICTED_KEYS_FIELD.length()).trim());
                } catch (NumberFormatException e) {
                    return 0L;
                }
            }
        }
        return 0L;
    }
}
