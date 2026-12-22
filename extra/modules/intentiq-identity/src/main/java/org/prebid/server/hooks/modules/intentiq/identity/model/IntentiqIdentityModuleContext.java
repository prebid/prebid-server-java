package org.prebid.server.hooks.modules.intentiq.identity.model;

public record IntentiqIdentityModuleContext(long startNanos,
                                            String abTestUuid,
                                            Long terminationCause,
                                            String partnerId) {
}
