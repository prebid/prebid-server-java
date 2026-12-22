package org.prebid.server.proto.openrtb.ext.response;

/**
 * Describes the allowed values for bidresponse.seatbid.bid[i].ext.prebid.deal.type
 */
public enum AdServerDealType {

    UNKNOWN(0),
    SPONSORSHIP(1),
    RESERVATION(2),
    NON_RESERVATION(3),
    HOUSE(4);

    private final int value;

    AdServerDealType(final int value) {
        this.value = value;
    }

    public int getValue() {
        return value;
    }
}
