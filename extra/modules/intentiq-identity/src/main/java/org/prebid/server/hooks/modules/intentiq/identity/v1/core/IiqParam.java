package org.prebid.server.hooks.modules.intentiq.identity.v1.core;

public enum IiqParam {

    AT("at"),
    MI("mi"),
    DPI("dpi"),
    PT("pt"),
    DPN("dpn"),
    SRVR_REQ("srvrReq"),
    SOURCE("source"),
    IP("ip"),
    IPV6("ipv6"),
    UAS("uas"),
    UH("uh"),
    PCID("pcid"),
    IDTYPE("idtype"),
    REF("ref"),
    IIQUID("iiquid"),
    GDPR("gdpr"),
    US_PRIVACY("us_privacy"),
    GPP("gpp"),
    GPP_SID("gpp_sid"),

    RTYPE("rtype"),
    RDATA("rdata");

    private final String key;

    IiqParam(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
