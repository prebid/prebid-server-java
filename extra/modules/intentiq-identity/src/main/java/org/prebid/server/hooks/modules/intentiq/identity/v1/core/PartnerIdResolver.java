package org.prebid.server.hooks.modules.intentiq.identity.v1.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.iab.openrtb.request.BidRequest;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.IntentiqIdentityProperties;
import org.prebid.server.proto.openrtb.ext.request.ExtRequest;

import java.util.List;

public final class PartnerIdResolver {

    public static final String EXT_FIELD = "intentiq";
    public static final String PARTNER_ID_FIELD = "partnerId";

    private PartnerIdResolver() {
    }

    public static Resolved resolve(IntentiqIdentityProperties properties, BidRequest bidRequest) {
        return resolve(properties, fromRequest(bidRequest));
    }

    public static Resolved resolve(IntentiqIdentityProperties properties, String requested) {
        final String configured = StringUtils.trimToNull(properties.getPartnerId());
        if (requested == null) {
            return new Resolved(configured, false);
        }

        final List<String> allowed = properties.getAllowedPartnerIds();
        if (allowed != null && allowed.stream().anyMatch(id -> requested.equals(StringUtils.trim(id)))) {
            return new Resolved(requested, false);
        }

        return new Resolved(configured, true);
    }

    public static String fromRequest(BidRequest bidRequest) {
        return fromNode(requestField(bidRequest));
    }

    private static JsonNode requestField(BidRequest bidRequest) {
        final ExtRequest ext = bidRequest != null ? bidRequest.getExt() : null;
        return ext != null ? ext.getProperty(EXT_FIELD) : null;
    }

    public static String fromNode(JsonNode intentiq) {
        final JsonNode partnerId = intentiq != null ? intentiq.get(PARTNER_ID_FIELD) : null;
        if (partnerId == null || !(partnerId.isTextual() || partnerId.isIntegralNumber())) {
            return null;
        }

        return StringUtils.trimToNull(partnerId.asText());
    }

    public static boolean hasRequestField(BidRequest bidRequest) {
        final ExtRequest ext = bidRequest != null ? bidRequest.getExt() : null;
        return ext != null && ext.containsProperty(EXT_FIELD);
    }

    public static BidRequest withoutRequestField(BidRequest bidRequest) {
        if (!hasRequestField(bidRequest)) {
            return bidRequest;
        }

        final ExtRequest ext = bidRequest.getExt();
        final ExtRequest stripped = ExtRequest.of(ext.getPrebid());
        stripped.addProperties(ext.getProperties());
        stripped.removeProperty(EXT_FIELD);
        return bidRequest.toBuilder().ext(stripped).build();
    }

    public record Resolved(String partnerId, boolean requestRejected) {
    }
}
