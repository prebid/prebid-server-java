package org.prebid.server.hooks.modules.intentiq.identity.cache;

import io.vertx.core.Future;

public interface IdentityStore {

    Future<String> get(String key);

    Future<Void> put(String key, String value, long ttlMs);

    Future<Void> delete(String key);
}
