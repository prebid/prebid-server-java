package org.prebid.server.bidder.riptide;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Dooh;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Publisher;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import io.vertx.core.MultiMap;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.bidder.Bidder;
import org.prebid.server.bidder.model.BidderBid;
import org.prebid.server.bidder.model.BidderCall;
import org.prebid.server.bidder.model.BidderError;
import org.prebid.server.bidder.model.HttpRequest;
import org.prebid.server.bidder.model.Price;
import org.prebid.server.bidder.model.Result;
import org.prebid.server.currency.CurrencyConversionService;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.json.DecodeException;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.proto.openrtb.ext.ExtPrebid;
import org.prebid.server.proto.openrtb.ext.request.riptide.ExtImpRiptide;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.proto.openrtb.ext.response.ExtBidPrebidVideo;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.HttpUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class RiptideBidder implements Bidder<BidRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpRiptide>> EXT_TYPE_REFERENCE = new TypeReference<>() {
    };
    private static final String OPENRTB_VERSION = "2.6";
    private static final String FLOOR_CURRENCY = "USD";
    private static final String DEFAULT_BID_CURRENCY = "USD";
    private static final List<String> PREBID_ONLY_IMP_EXT = List.of("bidder", "prebid");
    private static final Map<Integer, BidType> MTYPE_BID_TYPE = Map.of(
            1, BidType.banner,
            2, BidType.video,
            3, BidType.audio,
            4, BidType.xNative);

    private final String endpointUrl;
    private final CurrencyConversionService currencyConversionService;
    private final JacksonMapper mapper;

    public RiptideBidder(String endpointUrl,
                         CurrencyConversionService currencyConversionService,
                         JacksonMapper mapper) {

        this.endpointUrl = HttpUtil.validateUrl(Objects.requireNonNull(endpointUrl));
        this.currencyConversionService = Objects.requireNonNull(currencyConversionService);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest bidRequest) {
        final List<BidderError> errors = new ArrayList<>();
        final Map<String, List<Imp>> impsByPublisher = new TreeMap<>();
        for (Imp imp : bidRequest.getImp()) {
            try {
                final ExtImpRiptide extImp = parseImpExt(imp);
                final Imp modifiedImp = modifyImp(imp, extImp, bidRequest);
                impsByPublisher.computeIfAbsent(extImp.getPublisherId(), _ -> new ArrayList<>()).add(modifiedImp);
            } catch (PreBidException e) {
                errors.add(BidderError.badInput(e.getMessage()));
            }
        }

        final List<HttpRequest<BidRequest>> requests = impsByPublisher.entrySet().stream()
                .map(entry -> makeRequest(bidRequest, entry.getKey(), entry.getValue()))
                .toList();

        return Result.of(requests, errors);
    }

    private ExtImpRiptide parseImpExt(Imp imp) {
        final ExtImpRiptide extImp;
        try {
            extImp = mapper.mapper().convertValue(imp.getExt(), EXT_TYPE_REFERENCE).getBidder();
        } catch (IllegalArgumentException e) {
            throw new PreBidException("Invalid ext. Imp.Id: " + imp.getId());
        }
        if (StringUtils.isAnyEmpty(extImp.getPublisherId(), extImp.getPlacementId())) {
            throw new PreBidException("publisherId and placementId are required. Imp.Id: " + imp.getId());
        }
        return extImp;
    }

    private Imp modifyImp(Imp imp, ExtImpRiptide extImp, BidRequest bidRequest) {
        final Price bidFloorPrice = resolveBidFloor(imp, extImp, bidRequest);

        return imp.toBuilder()
                .tagid(extImp.getPlacementId())
                .bidfloor(bidFloorPrice.getValue())
                .bidfloorcur(bidFloorPrice.getCurrency())
                .ext(stripPrebidExt(imp))
                .build();
    }

    private static ObjectNode stripPrebidExt(Imp imp) {
        final ObjectNode modifiedExt = imp.getExt().deepCopy();
        modifiedExt.remove(PREBID_ONLY_IMP_EXT);
        return modifiedExt.isEmpty() ? null : modifiedExt;
    }

    private Price resolveBidFloor(Imp imp, ExtImpRiptide extImp, BidRequest bidRequest) {
        final BigDecimal bidFloor = imp.getBidfloor();
        final BigDecimal extBidFloor = extImp.getBidfloor();

        final Price initialBidFloorPrice = BidderUtil.isValidPrice(extBidFloor) && !BidderUtil.isValidPrice(bidFloor)
                ? Price.of(FLOOR_CURRENCY, extBidFloor)
                : Price.of(imp.getBidfloorcur(), bidFloor);

        return BidderUtil.shouldConvertBidFloor(initialBidFloorPrice, FLOOR_CURRENCY)
                ? convertBidFloor(initialBidFloorPrice, bidRequest)
                : initialBidFloorPrice;
    }

    private Price convertBidFloor(Price bidFloorPrice, BidRequest bidRequest) {
        final BigDecimal convertedPrice = currencyConversionService.convertCurrency(
                bidFloorPrice.getValue(),
                bidRequest,
                bidFloorPrice.getCurrency(),
                FLOOR_CURRENCY);

        return Price.of(FLOOR_CURRENCY, convertedPrice);
    }

    private HttpRequest<BidRequest> makeRequest(BidRequest bidRequest, String publisherId, List<Imp> imps) {
        final BidRequest modifiedRequest = modifyBidRequest(bidRequest, publisherId, imps);
        return BidderUtil.defaultRequest(modifiedRequest, headers(), endpointUrl, mapper);
    }

    private static BidRequest modifyBidRequest(BidRequest bidRequest, String publisherId, List<Imp> imps) {
        final Site site = bidRequest.getSite();
        final App app = bidRequest.getApp();
        final Dooh dooh = bidRequest.getDooh();

        return bidRequest.toBuilder()
                .imp(imps)
                .site(site != null ? modifySite(site, publisherId) : null)
                .app(app != null ? modifyApp(app, publisherId) : null)
                .dooh(dooh != null ? modifyDooh(dooh, publisherId) : null)
                .build();
    }

    private static Site modifySite(Site site, String publisherId) {
        return site.toBuilder().publisher(modifyPublisher(site.getPublisher(), publisherId)).build();
    }

    private static App modifyApp(App app, String publisherId) {
        return app.toBuilder().publisher(modifyPublisher(app.getPublisher(), publisherId)).build();
    }

    private static Dooh modifyDooh(Dooh dooh, String publisherId) {
        return dooh.toBuilder().publisher(modifyPublisher(dooh.getPublisher(), publisherId)).build();
    }

    private static Publisher modifyPublisher(Publisher publisher, String publisherId) {
        return Optional.ofNullable(publisher)
                .map(Publisher::toBuilder)
                .orElseGet(Publisher::builder)
                .id(publisherId)
                .build();
    }

    private static MultiMap headers() {
        return HttpUtil.headers().add(HttpUtil.X_OPENRTB_VERSION_HEADER, OPENRTB_VERSION);
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
        try {
            final BidResponse bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
            return extractBids(bidResponse, httpCall.getRequest().getPayload());
        } catch (DecodeException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private static Result<List<BidderBid>> extractBids(BidResponse bidResponse, BidRequest bidRequest) {
        if (bidResponse.getNbr() != null || CollectionUtils.isEmpty(bidResponse.getSeatbid())) {
            return Result.empty();
        }

        final Map<String, Imp> imps = bidRequest.getImp().stream()
                .collect(Collectors.toMap(Imp::getId, Function.identity(), (first, second) -> first));
        final String currency = StringUtils.defaultIfBlank(bidResponse.getCur(), DEFAULT_BID_CURRENCY);

        final List<BidderError> errors = new ArrayList<>();
        final List<BidderBid> bidderBids = new ArrayList<>();
        for (SeatBid seatBid : bidResponse.getSeatbid()) {
            if (seatBid == null || CollectionUtils.isEmpty(seatBid.getBid())) {
                continue;
            }

            for (Bid bid : seatBid.getBid()) {
                try {
                    bidderBids.add(makeBidderBid(bid, getBidType(bid, imps.get(bid.getImpid())), currency));
                } catch (PreBidException e) {
                    errors.add(BidderError.badServerResponse(e.getMessage()));
                }
            }
        }

        return Result.of(bidderBids, errors);
    }

    private static BidderBid makeBidderBid(Bid bid, BidType bidType, String currency) {
        final ExtBidPrebidVideo videoInfo = bidType == BidType.video
                ? ExtBidPrebidVideo.of(
                        Objects.requireNonNullElse(bid.getDur(), 0),
                        CollectionUtils.isNotEmpty(bid.getCat()) ? bid.getCat().getFirst() : null)
                : null;

        return BidderBid.builder()
                .bid(bid)
                .type(bidType)
                .bidCurrency(currency)
                .videoInfo(videoInfo)
                .build();
    }

    private static BidType getBidType(Bid bid, Imp imp) {
        if (imp == null) {
            throw new PreBidException("Bid %s is for imp %s, which is not in this request"
                    .formatted(bid.getId(), bid.getImpid()));
        }

        final Integer mType = bid.getMtype();
        if (mType != null && mType != 0) {
            return Optional.ofNullable(MTYPE_BID_TYPE.get(mType))
                    .orElseThrow(() -> new PreBidException("Unrecognized bid type for impression %s"
                            .formatted(bid.getImpid())));
        }

        final List<BidType> impTypes = Stream.of(
                        imp.getBanner() != null ? BidType.banner : null,
                        imp.getVideo() != null ? BidType.video : null,
                        imp.getAudio() != null ? BidType.audio : null,
                        imp.getXNative() != null ? BidType.xNative : null)
                .filter(Objects::nonNull)
                .toList();
        if (impTypes.size() != 1) {
            throw new PreBidException("Bid %s has no mtype and imp %s is not single-format"
                    .formatted(bid.getId(), bid.getImpid()));
        }
        return impTypes.getFirst();
    }
}
