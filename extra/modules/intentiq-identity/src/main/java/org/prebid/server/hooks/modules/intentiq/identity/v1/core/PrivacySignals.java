package org.prebid.server.hooks.modules.intentiq.identity.v1.core;

import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Regs;
import com.iab.openrtb.request.User;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.proto.openrtb.ext.request.ExtRegs;
import org.prebid.server.proto.openrtb.ext.request.ExtUser;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class PrivacySignals {

    private static final String NO_SIGNALS = "-";
    private static final int FINGERPRINT_HEX_LENGTH = 16;

    private PrivacySignals() {
    }

    public static String gdpr(BidRequest bidRequest) {
        final Regs regs = bidRequest.getRegs();
        if (regs == null) {
            return null;
        }
        final Integer gdpr = regs.getGdpr();
        if (gdpr != null) {
            return gdpr.toString();
        }
        final ExtRegs extRegs = regs.getExt();
        final Integer extGdpr = extRegs != null ? extRegs.getGdpr() : null;
        return extGdpr != null ? extGdpr.toString() : null;
    }

    public static String usPrivacy(BidRequest bidRequest) {
        final Regs regs = bidRequest.getRegs();
        if (regs == null) {
            return null;
        }
        final String usPrivacy = regs.getUsPrivacy();
        if (StringUtils.isNotBlank(usPrivacy)) {
            return usPrivacy;
        }
        final ExtRegs extRegs = regs.getExt();
        return extRegs != null ? extRegs.getUsPrivacy() : null;
    }

    public static String gpp(BidRequest bidRequest) {
        final Regs regs = bidRequest.getRegs();
        return regs != null ? regs.getGpp() : null;
    }

    public static String consent(BidRequest bidRequest) {
        final User user = bidRequest.getUser();
        if (user == null) {
            return null;
        }
        final String consent = user.getConsent();
        if (StringUtils.isNotBlank(consent)) {
            return consent;
        }
        final ExtUser extUser = user.getExt();
        return extUser != null ? extUser.getConsent() : null;
    }

    public static boolean isGdprWithoutConsent(BidRequest bidRequest) {
        return "1".equals(gdpr(bidRequest)) && StringUtils.isBlank(consent(bidRequest));
    }

    public static boolean isCoppa(BidRequest bidRequest) {
        final Regs regs = bidRequest.getRegs();
        return regs != null && Integer.valueOf(1).equals(regs.getCoppa());
    }

    public static String fingerprint(BidRequest bidRequest) {
        final String signals = Stream.of(gdpr(bidRequest), consent(bidRequest), usPrivacy(bidRequest),
                        gpp(bidRequest))
                .map(StringUtils::defaultString)
                .collect(Collectors.joining("|"));
        if (StringUtils.isBlank(signals.replace("|", ""))) {
            return NO_SIGNALS;
        }
        return HexFormat.of().formatHex(sha256(signals)).substring(0, FINGERPRINT_HEX_LENGTH);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
