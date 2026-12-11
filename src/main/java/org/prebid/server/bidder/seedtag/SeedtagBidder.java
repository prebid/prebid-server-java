package org.prebid.server.bidder.seedtag;

import com.fasterxml.jackson.core.type.TypeReference;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.Source;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import io.vertx.core.http.HttpMethod;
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
import org.prebid.server.proto.openrtb.ext.request.seedtag.ExtImpSeedtag;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.HttpUtil;
import org.prebid.server.util.Uri;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public class SeedtagBidder implements Bidder<BidRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpSeedtag>> SEEDTAG_EXT_TYPE_REFERENCE =
            new TypeReference<>() {
            };
    private static final String BIDDER_CURRENCY = "USD";
    private static final String INTEGRATION_TYPE_RON_ID = "ronId";
    private static final String TIMEOUT_NOTIFICATION_SOURCE = "PrebidServer";

    private final String endpointUrl;
    private final Uri timeoutNotificationUrl;
    private final JacksonMapper mapper;
    private final CurrencyConversionService currencyConversionService;

    public SeedtagBidder(String endpointUrl,
                         String timeoutNotificationUrl,
                         CurrencyConversionService currencyConversionService,
                         JacksonMapper mapper) {

        this.endpointUrl = HttpUtil.validateUrl(Objects.requireNonNull(endpointUrl));
        this.timeoutNotificationUrl = Uri.of(Objects.requireNonNull(timeoutNotificationUrl));
        this.currencyConversionService = Objects.requireNonNull(currencyConversionService);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest request) {
        final List<Imp> modifiedImps = new ArrayList<>();
        final List<BidderError> errors = new ArrayList<>();

        for (Imp imp : request.getImp()) {
            try {
                validateImpExt(imp);
                final Price bidFloorPrice = resolveBidFloor(imp, request);
                modifiedImps.add(modifyImp(imp, bidFloorPrice));
            } catch (PreBidException e) {
                errors.add(BidderError.badInput(e.getMessage()));
            }
        }

        if (modifiedImps.isEmpty()) {
            return Result.withErrors(errors);
        }

        final BidRequest modifiedBidRequest = request.toBuilder()
                .imp(modifiedImps)
                .cur(Collections.singletonList(BIDDER_CURRENCY))
                .build();
        return Result.of(
                Collections.singletonList(BidderUtil.defaultRequest(modifiedBidRequest, endpointUrl, mapper)),
                errors);
    }

    private void validateImpExt(Imp imp) {
        final ExtImpSeedtag ext = parseImpExt(imp);

        if (INTEGRATION_TYPE_RON_ID.equals(ext.getIntegrationType())) {
            if (StringUtils.isBlank(ext.getPublisherId())) {
                throw new PreBidException(
                        "imp id %s: publisherId is required when integrationType is '%s'"
                                .formatted(imp.getId(), INTEGRATION_TYPE_RON_ID));
            }
        } else {
            if (StringUtils.isBlank(ext.getAdUnitId())) {
                throw new PreBidException(
                        "imp id %s: adUnitId is required when integrationType is not '%s'"
                                .formatted(imp.getId(), INTEGRATION_TYPE_RON_ID));
            }
        }
    }

    private static Imp modifyImp(Imp imp, Price bidFloorPrice) {
        return imp.toBuilder()
                .bidfloorcur(bidFloorPrice.getCurrency())
                .bidfloor(bidFloorPrice.getValue())
                .build();
    }

    private Price resolveBidFloor(Imp imp, BidRequest bidRequest) {
        final Price initialBidFloorPrice = Price.of(imp.getBidfloorcur(), imp.getBidfloor());
        return BidderUtil.shouldConvertBidFloor(initialBidFloorPrice, BIDDER_CURRENCY)
                ? convertBidFloor(initialBidFloorPrice, bidRequest)
                : initialBidFloorPrice;
    }

    private Price convertBidFloor(Price bidFloorPrice, BidRequest bidRequest) {
        final BigDecimal convertedPrice = currencyConversionService.convertCurrency(
                bidFloorPrice.getValue(),
                bidRequest,
                bidFloorPrice.getCurrency(),
                BIDDER_CURRENCY);

        return Price.of(BIDDER_CURRENCY, convertedPrice);
    }

    @Override
    public HttpRequest<Void> makeTimeoutNotification(HttpRequest<BidRequest> httpRequest) {
        if (httpRequest == null || httpRequest.getPayload() == null) {
            return null;
        }

        final BidRequest bidRequest = httpRequest.getPayload();
        final App app = bidRequest.getApp();
        final Site site = bidRequest.getSite();
        final Source source = bidRequest.getSource();

        final String uri = timeoutNotificationUrl
                .addQueryParam("source", TIMEOUT_NOTIFICATION_SOURCE)
                .addQueryParam("publisherToken", firstNonEmpty(bidRequest, ExtImpSeedtag::getPublisherId))
                .addQueryParam("bundle", app != null ? StringUtils.stripToNull(app.getBundle()) : null)
                .addQueryParam("domain", site != null ? StringUtils.stripToNull(site.getDomain()) : null)
                .addQueryParam("adUnitId", firstNonEmpty(bidRequest, ExtImpSeedtag::getAdUnitId))
                .addQueryParam("tid", source != null ? StringUtils.stripToNull(source.getTid()) : null)
                .addQueryParam("timeout", Long.toString(bidRequest.getTmax()))
                .expand();

        return HttpRequest.<Void>builder()
                .method(HttpMethod.GET)
                .uri(uri)
                .body(new byte[0])
                .build();
    }

    private String firstNonEmpty(BidRequest bidRequest, Function<ExtImpSeedtag, String> value) {
        for (Imp imp : bidRequest.getImp()) {
            final String found = StringUtils.stripToNull(value.apply(parseImpExt(imp)));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private ExtImpSeedtag parseImpExt(Imp imp) {
        try {
            return mapper.mapper().convertValue(imp.getExt(), SEEDTAG_EXT_TYPE_REFERENCE).getBidder();
        } catch (Exception e) {
            throw new PreBidException("Invalid imp.ext.bidder for imp id: %s".formatted(imp.getId()));
        }
    }

    @Override
    public final Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
        try {
            final BidResponse bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
            final List<BidderError> errors = new ArrayList<>();
            final List<BidderBid> bidderBids = extractBids(bidResponse, errors);
            return Result.of(bidderBids, errors);
        } catch (DecodeException | PreBidException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private static List<BidderBid> extractBids(BidResponse bidResponse, List<BidderError> errors) {
        if (bidResponse == null || CollectionUtils.isEmpty(bidResponse.getSeatbid())) {
            return Collections.emptyList();
        }

        return bidResponse.getSeatbid().stream()
                .filter(Objects::nonNull)
                .map(SeatBid::getBid)
                .filter(Objects::nonNull)
                .flatMap(Collection::stream)
                .filter(Objects::nonNull)
                .map(bid -> makeBidderBid(bid, errors))
                .filter(Objects::nonNull)
                .toList();
    }

    private static BidderBid makeBidderBid(Bid bid, List<BidderError> errors) {
        final BidType bidType;
        try {
            bidType = getBidType(bid);
        } catch (PreBidException e) {
            errors.add(BidderError.badServerResponse(e.getMessage()));
            return null;
        }

        return BidderBid.of(bid, bidType, BIDDER_CURRENCY);
    }

    private static BidType getBidType(Bid bid) {
        return switch (bid.getMtype()) {
            case 1 -> BidType.banner;
            case 2 -> BidType.video;
            default -> throw new PreBidException("Invalid bid.mtype for bid.id: '%s'".formatted(bid.getId()));
        };
    }
}
