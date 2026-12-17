package org.prebid.server.auction.model;

/**
 * How the value of a {@link ClientIpHeader} is written.
 */
public enum ClientIpHeaderFormat {

    /**
     * A bare IPv4 or IPv6 address. The default.
     */
    IP,

    /**
     * An address followed by a port: {@code 203.0.113.7:443}, {@code [2001:db8::1]:443}, or an IPv6 address without
     * brackets such as {@code 2001:db8::1:443}, where everything after the last colon is the port. CloudFront's
     * {@code CloudFront-Viewer-Address} header is written this way.
     */
    IP_PORT
}
