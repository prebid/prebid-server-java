package org.prebid.server.hooks.modules.intentiq.identity.v1.core;

import org.apache.commons.lang3.StringUtils;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import ua_parser.Client;
import ua_parser.Parser;

import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class DeviceUserAgent {

    private static final Parser UA_PARSER = new Parser();
    private static final Cache<String, String> NORMALIZED_BY_UA = Caffeine.newBuilder()
            .maximumSize(10_000)
            .build();
    private static final String UNKNOWN = "Other";

    private DeviceUserAgent() {
    }

    public static String normalize(String ua) {
        if (StringUtils.isBlank(ua)) {
            return StringUtils.EMPTY;
        }

        return NORMALIZED_BY_UA.get(ua, DeviceUserAgent::parse);
    }

    private static String parse(String ua) {
        final Client client = UA_PARSER.parse(ua);
        final String os = client.os != null ? token(client.os.family, client.os.major) : null;
        final String browser = client.userAgent != null
                ? token(client.userAgent.family, client.userAgent.major)
                : null;
        final String device = client.device != null ? token(client.device.family, null) : null;

        return Stream.of(os, browser, device)
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.joining("_"));
    }

    private static String token(String family, String version) {
        if (StringUtils.isBlank(family) || UNKNOWN.equals(family)) {
            return null;
        }
        final String value = family + StringUtils.defaultString(version);
        return Optional.of(value.replaceAll("\\s+", "")).filter(StringUtils::isNotBlank).orElse(null);
    }
}
