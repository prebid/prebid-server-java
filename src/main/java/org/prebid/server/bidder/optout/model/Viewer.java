package org.prebid.server.bidder.optout.model;

import lombok.Value;

@Value(staticConstructor = "of")
public class Viewer {

    String id;

    String matcher;
}
