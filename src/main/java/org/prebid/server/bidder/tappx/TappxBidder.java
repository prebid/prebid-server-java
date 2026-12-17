package org.prebid.server.bidder.tappx;

import com.fasterxml.jackson.core.type.TypeReference;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.response.BidResponse;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.bidder.Bidder;
import org.prebid.server.bidder.model.BidderBid;
import org.prebid.server.bidder.model.BidderCall;
import org.prebid.server.bidder.model.BidderError;
import org.prebid.server.bidder.model.HttpRequest;
import org.prebid.server.bidder.model.Result;
import org.prebid.server.bidder.tappx.model.TappxBidderExt;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.json.DecodeException;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.proto.openrtb.ext.ExtPrebid;
import org.prebid.server.proto.openrtb.ext.request.ExtRequest;
import org.prebid.server.proto.openrtb.ext.request.tappx.ExtImpTappx;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.Uri;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public class TappxBidder implements Bidder<BidRequest> {

    private static final String SUBDOMAIN_MACRO = "subdomain";
    private static final String PATH_MACRO = "path";

    private static final String VERSION = "1.6";
    private static final String TYPE_CNN = "prebid";

    private static final TypeReference<ExtPrebid<?, ExtImpTappx>> TAPX_EXT_TYPE_REFERENCE =
            new TypeReference<>() {
            };
    private static final Pattern NEW_ENDPOINT_PATTERN = Pattern.compile("^(zz|vz)[0-9]{3,}([a-z]{2,3}|test)$");

    private final Uri endpoint;
    private final Clock clock;
    private final JacksonMapper mapper;

    public TappxBidder(String endpointUrl, Clock clock, JacksonMapper mapper) {
        this.endpoint = Uri.of(endpointUrl);
        this.clock = Objects.requireNonNull(clock);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest request) {
        final List<Imp> imps = request.getImp();

        final ExtImpTappx extImpTappx;
        final String url;
        try {
            extImpTappx = parseImpExt(imps.getFirst());
            url = resolveUrl(extImpTappx, request.getTest());
        } catch (PreBidException e) {
            return Result.withError(BidderError.badInput(e.getMessage()));
        }

        final BidRequest modifiedRequest = modifyRequest(request, modifyImps(imps, extImpTappx), extImpTappx);
        return Result.withValue(makeHttpRequest(modifiedRequest, url));
    }

    private ExtImpTappx parseImpExt(Imp imp) {
        try {
            return mapper.mapper().convertValue(imp.getExt(), TAPX_EXT_TYPE_REFERENCE).getBidder();
        } catch (IllegalArgumentException e) {
            throw new PreBidException(e.getMessage(), e);
        }
    }

    private static List<Imp> modifyImps(List<Imp> imps, ExtImpTappx extImpTappx) {
        final List<Imp> modifiedImps = new ArrayList<>(imps);
        modifiedImps.set(0, modifyImp(imps.getFirst(), extImpTappx));

        return modifiedImps;
    }

    private String resolveUrl(ExtImpTappx extImpTappx, Integer test) {
        final String subdomainPart = extImpTappx.getEndpoint();
        final boolean isNewEndpoint = NEW_ENDPOINT_PATTERN.matcher(subdomainPart).matches();
        final String subdomain = isNewEndpoint ? subdomainPart + ".pub" : "ssp.api";

        return endpoint
                .replaceMacro(SUBDOMAIN_MACRO, subdomain)
                .replaceMacro(
                        PATH_MACRO,
                        isNewEndpoint
                                ? List.of("rtb", StringUtils.EMPTY)
                                : List.of("rtb", "v2", subdomainPart))
                .addQueryParam("tappxkey", extImpTappx.getTappxkey())
                .addQueryParam("v", VERSION)
                .addQueryParam("type_cnn", TYPE_CNN)
                .addQueryParam("ts", !BidderUtil.isNullOrZero(test) ? String.valueOf(clock.millis()) : null)
                .expand();
    }

    private static Imp modifyImp(Imp imp, ExtImpTappx extImpTappx) {
        final BigDecimal extBidFloor = extImpTappx.getBidfloor();

        return extBidFloor != null && extBidFloor.signum() == 1
                ? imp.toBuilder().bidfloor(extBidFloor).build()
                : imp;
    }

    private BidRequest modifyRequest(BidRequest request, List<Imp> imps, ExtImpTappx extImpTappx) {
        return request.toBuilder()
                .imp(imps)
                .ext(createRequestExt(extImpTappx))
                .build();
    }

    private ExtRequest createRequestExt(ExtImpTappx extImpTappx) {
        final TappxBidderExt tappxBidderExt = TappxBidderExt.builder()
                .tappxkey(extImpTappx.getTappxkey())
                .mktag(extImpTappx.getMktag())
                .bcid(extImpTappx.getBcid())
                .bcrid(extImpTappx.getBcrid())
                .build();

        final ExtRequest extRequest = ExtRequest.empty();
        extRequest.addProperty("bidder", mapper.mapper().valueToTree(tappxBidderExt));
        return extRequest;
    }

    private HttpRequest<BidRequest> makeHttpRequest(BidRequest request, String endpointUrl) {
        return BidderUtil.defaultRequest(request, endpointUrl, mapper);
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
        try {
            final BidResponse bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
            return Result.withValues(extractBids(httpCall.getRequest().getPayload(), bidResponse));
        } catch (DecodeException | PreBidException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private static List<BidderBid> extractBids(BidRequest bidRequest, BidResponse bidResponse) {
        return bidResponse == null || CollectionUtils.isEmpty(bidResponse.getSeatbid())
                ? Collections.emptyList()
                : bidsFromResponse(bidRequest, bidResponse);
    }

    private static List<BidderBid> bidsFromResponse(BidRequest bidRequest, BidResponse bidResponse) {
        return bidResponse.getSeatbid().stream()
                .filter(Objects::nonNull)
                .filter(seatBid -> seatBid.getBid() != null)
                .flatMap(seatBid -> seatBid.getBid().stream()
                        .map(bid -> BidderBid.of(seatBid.getSeat(),
                                bid, getBidType(bid.getImpid(), bidRequest.getImp()), bidResponse.getCur())))
                .toList();
    }

    private static BidType getBidType(String impId, List<Imp> imps) {
        for (Imp imp : imps) {
            if (imp.getId().equals(impId) && imp.getVideo() != null) {
                return BidType.video;
            }
        }
        return BidType.banner;
    }
}
