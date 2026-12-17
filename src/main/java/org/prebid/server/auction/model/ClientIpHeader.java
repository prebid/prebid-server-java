package org.prebid.server.auction.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A request header that may carry the client's IP address. A value may hold several addresses separated by commas,
 * as X-Forwarded-For does; they are tried from left to right.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor(staticName = "of")
public class ClientIpHeader {

    String name;

    ClientIpHeaderFormat format;
}
