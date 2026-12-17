package org.prebid.server.auction;

import de.malkusch.whoisServerList.publicSuffixList.PublicSuffixList;
import io.vertx.core.MultiMap;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.prebid.server.auction.model.ClientIpHeader;
import org.prebid.server.auction.model.ClientIpHeaderFormat;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.model.CaseInsensitiveMultiMap;
import org.prebid.server.model.HttpRequestContext;
import org.prebid.server.util.HttpUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Convenient place to keep utilities for extracting parameters from HTTP request with intention to use them in auction.
 */
public class ImplicitParametersExtractor {

    /**
     * The headers read, in order, for the client's IP address when no others are configured.
     */
    public static final List<ClientIpHeader> DEFAULT_IP_HEADERS = List.of(
            ClientIpHeader.of("True-Client-IP", ClientIpHeaderFormat.IP),
            ClientIpHeader.of("X-Forwarded-For", ClientIpHeaderFormat.IP),
            ClientIpHeader.of("X-Real-IP", ClientIpHeaderFormat.IP),
            ClientIpHeader.of("X-Device-IP", ClientIpHeaderFormat.IP));

    private final PublicSuffixList psl;
    private final List<ClientIpHeader> ipHeaders;

    public ImplicitParametersExtractor(PublicSuffixList psl) {
        this(psl, null);
    }

    public ImplicitParametersExtractor(PublicSuffixList psl, List<ClientIpHeader> ipHeaders) {
        this.psl = Objects.requireNonNull(psl);
        this.ipHeaders = CollectionUtils.isEmpty(ipHeaders) ? DEFAULT_IP_HEADERS : validated(ipHeaders);
    }

    private static List<ClientIpHeader> validated(List<ClientIpHeader> ipHeaders) {
        return ipHeaders.stream()
                .map(header -> {
                    if (header == null || StringUtils.isBlank(header.getName())) {
                        throw new IllegalArgumentException("client-ip.headers has an entry with no name");
                    }
                    final ClientIpHeaderFormat format = ObjectUtils.defaultIfNull(
                            header.getFormat(), ClientIpHeaderFormat.IP);
                    return ClientIpHeader.of(header.getName().trim(), format);
                })
                .toList();
    }

    /**
     * Determines Referer by checking 'url_override' request parameter, or if it's empty 'Referer' header. Then if
     * result is not blank and missing 'http://' prefix appends it.
     */
    public String refererFrom(HttpRequestContext request) {
        final String urlOverride = request.getQueryParams().get("url_override");
        final String url = StringUtils.isNotBlank(urlOverride) ? urlOverride
                : StringUtils.trimToNull(request.getHeaders().get(HttpUtil.REFERER_HEADER));

        return StringUtils.isNotBlank(url) && !Strings.CS.startsWith(url, "http")
                ? "http://" + url
                : url;
    }

    /**
     * Determines top-level domain of the passed host name.
     *
     * @throws PreBidException if top level domain could not be derived from the host name
     */
    public String domainFrom(String host) throws PreBidException {
        if (StringUtils.isBlank(host)) {
            throw new PreBidException("Host is not defined or can not be derived from request");
        }

        final String domain = psl.getRegistrableDomain(host);

        if (domain == null) {
            // null means effective top level domain plus one couldn't be derived
            throw new PreBidException("Cannot derive eTLD+1 for host " + host);
        }

        return domain;
    }

    /**
     * Determines IP-Address candidates by checking http headers and remote host address.
     */
    public List<String> ipFrom(CaseInsensitiveMultiMap headers, String host) {
        return ipFrom(headers::get, host);
    }

    public List<String> ipFrom(MultiMap headers, String host) {
        return ipFrom(headers::get, host);
    }

    private List<String> ipFrom(Function<String, String> headerGetter, String host) {
        final List<String> candidates = new ArrayList<>();
        for (ClientIpHeader header : ipHeaders) {
            final String value = headerGetter.apply(header.getName());
            if (value == null) {
                continue;
            }
            for (String candidate : value.split(",")) {
                candidates.add(header.getFormat() == ClientIpHeaderFormat.IP_PORT
                        ? stripPort(StringUtils.trim(candidate))
                        : candidate);
            }
        }
        candidates.add(host);

        return candidates.stream()
                .map(StringUtils::trimToNull)
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * Removes the port from an address written as {@code host:port}, {@code [host]:port}, or an IPv6 address without
     * brackets followed by {@code :port}. Returns the value unchanged if it has no port.
     */
    static String stripPort(String value) {
        if (StringUtils.isEmpty(value)) {
            return value;
        }
        if (value.startsWith("[")) {
            final int end = value.indexOf("]:");
            return end > 0 ? value.substring(1, end) : value;
        }
        final int lastColon = value.lastIndexOf(':');
        return lastColon > 0 ? value.substring(0, lastColon) : value;
    }

    /**
     * Determines User-Agent by checking 'User-Agent' http header.
     */
    public String uaFrom(HttpRequestContext request) {
        return Optional.ofNullable(getTrimmedHeader(request, HttpUtil.USER_AGENT_HEADER))
                .orElseGet(() -> getTrimmedHeader(request, HttpUtil.X_DEVICE_USER_AGENT_HEADER));
    }

    private static String getTrimmedHeader(HttpRequestContext request, CharSequence header) {
        return StringUtils.trimToNull(request.getHeaders().get(header));
    }

    /**
     * Determines the value of 'secure' flag by checking if 'X-Forwarded-Proto' contains 'value' or if HTTP request
     * scheme is 'https'. Returns 1 if one of these conditions evaluates to true or null otherwise.
     */
    public Integer secureFrom(HttpRequestContext httpRequest) {
        return Strings.CI.equals(httpRequest.getHeaders().get("X-Forwarded-Proto"), "https")
                || Strings.CI.equals(httpRequest.getScheme(), "https")
                ? 1 : null;
    }

    public String gpcFrom(HttpRequestContext httpRequest) {
        final String gpcAsString = httpRequest.getHeaders().get(HttpUtil.SEC_GPC_HEADER);
        return "1".equals(gpcAsString) || "\"1\"".equals(gpcAsString) ? "1" : null;
    }
}
