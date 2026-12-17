package org.prebid.server.bidder.floxis;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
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
import org.prebid.server.proto.openrtb.ext.request.floxis.ExtImpFloxis;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.proto.openrtb.ext.response.ExtBidPrebid;
import org.prebid.server.proto.openrtb.ext.response.ExtBidPrebidMeta;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.Uri;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class FloxisBidder implements Bidder<BidRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpFloxis>> FLOXIS_EXT_TYPE_REFERENCE =
            new TypeReference<>() {
            };
    private static final TypeReference<ExtPrebid<ExtBidPrebid, ?>> EXT_PREBID_TYPE_REFERENCE =
            new TypeReference<>() {
            };

    private static final String HOST_MACRO = "Host";
    private static final String SEAT_MACRO = "SeatId";

    private static final String DEFAULT_REGION = "us-e";
    private static final String DEFAULT_PARTNER = "floxis";
    private static final String BIDDER_CURRENCY = "USD";

    private final Uri endpointUrl;
    private final CurrencyConversionService currencyConversionService;
    private final JacksonMapper mapper;

    public FloxisBidder(String endpointUrl,
                        CurrencyConversionService currencyConversionService,
                        JacksonMapper mapper) {

        this.endpointUrl = Uri.of(endpointUrl);
        this.currencyConversionService = Objects.requireNonNull(currencyConversionService);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest request) {
        final List<BidderError> errors = new ArrayList<>();
        final Map<String, List<Imp>> impsByUrl = new LinkedHashMap<>();

        for (Imp imp : request.getImp()) {
            final ExtImpFloxis impExt;
            final Imp modifiedImp;
            try {
                impExt = parseImpExt(imp);
                modifiedImp = modifyImp(imp, request);
            } catch (PreBidException e) {
                errors.add(BidderError.badInput(e.getMessage()));
                continue;
            }

            impsByUrl.computeIfAbsent(resolveUrl(impExt), key -> new ArrayList<>()).add(modifiedImp);
        }

        final List<String> currencies = resolveCurrencies(request.getCur());
        final List<HttpRequest<BidRequest>> httpRequests = impsByUrl.entrySet().stream()
                .map(entry -> BidderUtil.defaultRequest(
                        request.toBuilder().imp(entry.getValue()).cur(currencies).build(),
                        entry.getKey(),
                        mapper))
                .toList();

        return Result.of(httpRequests, errors);
    }

    private ExtImpFloxis parseImpExt(Imp imp) {
        final ExtImpFloxis impExt;
        try {
            impExt = mapper.mapper().convertValue(imp.getExt(), FLOXIS_EXT_TYPE_REFERENCE).getBidder();
        } catch (IllegalArgumentException e) {
            throw new PreBidException("invalid imp.ext.bidder for imp %s: %s".formatted(imp.getId(), e.getMessage()));
        }

        final String region = StringUtils.isBlank(impExt.getRegion())
                ? DEFAULT_REGION
                : impExt.getRegion().toLowerCase(Locale.ROOT);
        final String partner = StringUtils.isBlank(impExt.getPartner())
                ? DEFAULT_PARTNER
                : impExt.getPartner().toLowerCase(Locale.ROOT);

        return ExtImpFloxis.of(impExt.getSeat(), region, partner);
    }

    private Imp modifyImp(Imp imp, BidRequest request) {
        final Price bidFloorPrice = Price.of(imp.getBidfloorcur(), imp.getBidfloor());
        if (!BidderUtil.shouldConvertBidFloor(bidFloorPrice, BIDDER_CURRENCY)) {
            return imp;
        }

        final BigDecimal convertedPrice = currencyConversionService.convertCurrency(
                bidFloorPrice.getValue(), request, bidFloorPrice.getCurrency(), BIDDER_CURRENCY);

        return imp.toBuilder()
                .bidfloor(convertedPrice)
                .bidfloorcur(BIDDER_CURRENCY)
                .build();
    }

    private static List<String> resolveCurrencies(List<String> currencies) {
        return CollectionUtils.isEmpty(currencies) || currencies.contains(BIDDER_CURRENCY)
                ? currencies
                : Collections.singletonList(BIDDER_CURRENCY);
    }

    private String resolveUrl(ExtImpFloxis impExt) {
        return endpointUrl
                .replaceMacro(HOST_MACRO, resolveBidHost(impExt))
                .replaceMacro(SEAT_MACRO, impExt.getSeat())
                .expand();
    }

    private static String resolveBidHost(ExtImpFloxis impExt) {
        final String partner = impExt.getPartner();
        final String region = impExt.getRegion();
        return partner.equals(DEFAULT_PARTNER) ? region : partner + "-" + region;
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
        try {
            final BidResponse bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
            final List<BidderError> errors = new ArrayList<>();
            final List<Imp> imps = httpCall.getRequest().getPayload().getImp();
            final List<BidderBid> bidderBids = extractBids(bidResponse, imps, errors);
            return Result.of(bidderBids, errors);
        } catch (DecodeException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private List<BidderBid> extractBids(BidResponse bidResponse, List<Imp> imps, List<BidderError> errors) {
        if (bidResponse == null || CollectionUtils.isEmpty(bidResponse.getSeatbid())) {
            return Collections.emptyList();
        }

        return bidResponse.getSeatbid().stream()
                .filter(Objects::nonNull)
                .filter(seatBid -> CollectionUtils.isNotEmpty(seatBid.getBid()))
                .flatMap(seatBid -> seatBid.getBid().stream()
                        .filter(Objects::nonNull)
                        .map(bid -> BidderBid.of(
                                seatBid.getSeat(), makeBidderBid(bid, imps, bidResponse.getCur(), errors))))
                .filter(Objects::nonNull)
                .toList();
    }

    private BidderBid makeBidderBid(Bid bid, List<Imp> imps, String currency, List<BidderError> errors) {
        try {
            return BidderBid.of(addAdvertiserDomains(bid), getMediaTypeForBid(imps, bid), currency);
        } catch (PreBidException e) {
            errors.add(BidderError.badServerResponse(e.getMessage()));
            return null;
        }
    }

    private Bid addAdvertiserDomains(Bid bid) {
        if (CollectionUtils.isEmpty(bid.getAdomain())) {
            return bid;
        }

        final ExtBidPrebid prebid = parseExtBidPrebid(bid.getExt());
        final ExtBidPrebidMeta meta = Optional.ofNullable(prebid)
                .map(ExtBidPrebid::getMeta)
                .map(ExtBidPrebidMeta::toBuilder)
                .orElseGet(ExtBidPrebidMeta::builder)
                .advertiserDomains(bid.getAdomain())
                .build();
        final ExtBidPrebid modifiedPrebid = Optional.ofNullable(prebid)
                .map(ExtBidPrebid::toBuilder)
                .orElseGet(ExtBidPrebid::builder)
                .meta(meta)
                .build();

        final ObjectNode ext = bid.getExt() != null ? bid.getExt().deepCopy() : mapper.mapper().createObjectNode();
        ext.set("prebid", mapper.mapper().valueToTree(modifiedPrebid));
        return bid.toBuilder().ext(ext).build();
    }

    private ExtBidPrebid parseExtBidPrebid(ObjectNode ext) {
        try {
            return ext != null
                    ? mapper.mapper().convertValue(ext, EXT_PREBID_TYPE_REFERENCE).getPrebid()
                    : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static BidType getMediaTypeForBid(List<Imp> imps, Bid bid) {
        final Imp imp = imps.stream()
                .filter(currentImp -> Objects.equals(currentImp.getId(), bid.getImpid()))
                .findFirst()
                .orElseThrow(() -> new PreBidException(
                        "unable to find impression %s for bid".formatted(bid.getImpid())));

        final Integer mtype = bid.getMtype();
        if (mtype != null && mtype != 0) {
            return switch (mtype) {
                case 1 -> BidType.banner;
                case 2 -> BidType.video;
                case 3 -> BidType.audio;
                case 4 -> BidType.xNative;
                default -> throw new PreBidException(
                        "unsupported bid.mtype %d for impression %s".formatted(mtype, bid.getImpid()));
            };
        }

        if (countFormats(imp) != 1) {
            throw new PreBidException(
                    "unable to resolve a single media type for impression %s; set bid.mtype"
                            .formatted(bid.getImpid()));
        }

        if (imp.getBanner() != null) {
            return BidType.banner;
        } else if (imp.getVideo() != null) {
            return BidType.video;
        } else if (imp.getAudio() != null) {
            return BidType.audio;
        } else {
            return BidType.xNative;
        }
    }

    private static int countFormats(Imp imp) {
        int formats = 0;
        if (imp.getBanner() != null) {
            formats++;
        }
        if (imp.getVideo() != null) {
            formats++;
        }
        if (imp.getAudio() != null) {
            formats++;
        }
        if (imp.getXNative() != null) {
            formats++;
        }
        return formats;
    }
}
