package org.prebid.server.bidder.smarthub;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpMethod;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.bidder.Bidder;
import org.prebid.server.bidder.model.BidderBid;
import org.prebid.server.bidder.model.BidderCall;
import org.prebid.server.bidder.model.BidderError;
import org.prebid.server.bidder.model.HttpRequest;
import org.prebid.server.bidder.model.Result;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.json.DecodeException;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.proto.openrtb.ext.ExtPrebid;
import org.prebid.server.proto.openrtb.ext.request.smarthub.ExtImpSmarthub;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.util.HttpUtil;
import org.prebid.server.util.Uri;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class SmarthubBidder implements Bidder<BidRequest> {

    private static final String HOST_MACRO = "Host";
    private static final String ACCOUNT_ID_MACRO = "AccountID";
    private static final String SOURCE_ID_MACRO = "SourceId";
    private static final TypeReference<ExtPrebid<?, ExtImpSmarthub>> SMARTHUB_EXT_TYPE_REFERENCE =
            new TypeReference<>() {
            };

    private final Uri endpoint;
    private final JacksonMapper mapper;

    public SmarthubBidder(String endpoint, JacksonMapper mapper) {
        this.endpoint = Uri.of(endpoint);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest request) {
        final Imp firstImp = request.getImp().getFirst();
        final ExtImpSmarthub extImpSmarthub;
        try {
            extImpSmarthub = mapper.mapper().convertValue(firstImp.getExt(), SMARTHUB_EXT_TYPE_REFERENCE).getBidder();
        } catch (IllegalArgumentException e) {
            return Result.withError(BidderError.badInput(e.getMessage()));
        }

        return Result.withValue(HttpRequest.<BidRequest>builder()
                .method(HttpMethod.POST)
                .body(mapper.encodeToBytes(request))
                .uri(buildEndpointUrl(extImpSmarthub))
                .payload(request)
                .headers(resolveHeaders())
                .build());
    }

    private MultiMap resolveHeaders() {
        return HttpUtil.headers().add("Prebid-Adapter-Ver", "1.0.0");
    }

    private String buildEndpointUrl(ExtImpSmarthub extImpSmarthub) {
        return endpoint
                .replaceMacro(HOST_MACRO, StringUtils.defaultString(extImpSmarthub.getPartnerName()))
                .replaceMacro(ACCOUNT_ID_MACRO, extImpSmarthub.getSeat())
                .replaceMacro(SOURCE_ID_MACRO, extImpSmarthub.getToken())
                .expand();
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
        try {
            final BidResponse bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
            return Result.withValues(extractBids(bidResponse));
        } catch (DecodeException | PreBidException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private List<BidderBid> extractBids(BidResponse bidResponse) {
        final List<SeatBid> seatBid = bidResponse != null ? bidResponse.getSeatbid() : null;
        final SeatBid firstSeatBid = CollectionUtils.isNotEmpty(seatBid) ? seatBid.getFirst() : null;
        final List<Bid> bids = firstSeatBid != null ? firstSeatBid.getBid() : null;
        final Bid firstBid = CollectionUtils.isNotEmpty(bids) ? bids.getFirst() : null;

        if (firstBid == null) {
            throw new PreBidException("SeatBid[0].Bid[0] cannot be empty");
        }
        return Collections.singletonList(BidderBid.of(firstSeatBid.getSeat(), toBidderBid(bidResponse, firstBid)));
    }

    private BidderBid toBidderBid(BidResponse bidResponse, Bid bid) {
        try {
            return BidderBid.of(bid, getBidType(bid.getExt()), bidResponse.getCur());
        } catch (IllegalArgumentException | PreBidException e) {
            throw new PreBidException(e.getMessage());
        }
    }

    private BidType getBidType(ObjectNode bidExt) {
        final JsonNode typeNode = bidExt != null && !bidExt.isEmpty() ? bidExt.get("mediaType") : null;
        if (typeNode == null || !typeNode.isTextual()) {
            throw new PreBidException("missing bid ext");
        }
        return mapper.mapper().convertValue(typeNode.asText(), BidType.class);
    }
}
