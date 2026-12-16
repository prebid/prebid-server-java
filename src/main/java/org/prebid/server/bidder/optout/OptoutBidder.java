package org.prebid.server.bidder.optout;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ContainerNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.Banner;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Regs;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.User;
import com.iab.openrtb.response.Bid;
import com.iabtcf.decoder.TCString;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpMethod;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.prebid.server.bidder.Bidder;
import org.prebid.server.bidder.model.BidderBid;
import org.prebid.server.bidder.model.BidderCall;
import org.prebid.server.bidder.model.BidderError;
import org.prebid.server.bidder.model.HttpRequest;
import org.prebid.server.bidder.model.Result;
import org.prebid.server.bidder.optout.model.AdSize;
import org.prebid.server.bidder.optout.model.CurrencySettings;
import org.prebid.server.bidder.optout.model.Meta;
import org.prebid.server.bidder.optout.model.OptoutBid;
import org.prebid.server.bidder.optout.model.OptoutRequest;
import org.prebid.server.bidder.optout.model.OptoutResponse;
import org.prebid.server.bidder.optout.model.OptoutSlot;
import org.prebid.server.bidder.optout.model.Viewer;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.json.DecodeException;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.privacy.gdpr.vendorlist.proto.PurposeCode;
import org.prebid.server.proto.openrtb.ext.ExtPrebid;
import org.prebid.server.proto.openrtb.ext.request.ExtApp;
import org.prebid.server.proto.openrtb.ext.request.ExtSite;
import org.prebid.server.proto.openrtb.ext.request.ExtUser;
import org.prebid.server.proto.openrtb.ext.request.optout.ExtImpOptout;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.HttpUtil;
import org.prebid.server.util.ObjectUtil;
import org.prebid.server.util.StreamUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class OptoutBidder implements Bidder<OptoutRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpOptout>> TYPE_REFERENCE = new TypeReference<>() {
    };
    private static final TypeReference<List<OptoutBid>> OPTOUT_BID_LIST_TYPE_REFERENCE = new TypeReference<>() {
    };

    private static final int OPTOUT_VENDOR_ID = 227;
    private static final int DEFAULT_TTL = 300;
    private static final String DEFAULT_BID_CURRENCY = "EUR";
    private static final String MATCHER_NAME = "PREBID";
    private static final String SDK_VERSION = "prebid-server";
    private static final String X_DEVICE_USER_AGENT_HEADER = "X-Device-User-Agent";

    private final String endpointUrl;
    private final JacksonMapper mapper;

    public OptoutBidder(String endpointUrl, JacksonMapper mapper) {
        this.endpointUrl = HttpUtil.validateUrl(Objects.requireNonNull(endpointUrl));
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<OptoutRequest>>> makeHttpRequests(BidRequest request) {
        final List<BidderError> errors = new ArrayList<>();
        final List<OptoutSlot> slots = new ArrayList<>();
        String publisher = "";
        boolean includeOrtb2 = false;

        for (Imp imp : request.getImp()) {
            try {
                validateImp(imp);

                final ExtImpOptout extImp = parseImpExt(imp);
                publisher = slots.isEmpty()
                        ? extImp.getPublisher()
                        : validatePublisher(publisher, extImp.getPublisher(), imp.getId());

                slots.add(createSlot(imp, extImp));
                includeOrtb2 = includeOrtb2 || BooleanUtils.isTrue(extImp.getIncludeOrtb2());
            } catch (PreBidException e) {
                errors.add(BidderError.badInput(e.getMessage()));
            }
        }

        if (slots.isEmpty()) {
            return Result.withErrors(errors);
        }

        final BidRequest maskedRequest = maskRequest(request);
        final OptoutRequest optOutRequest = createOptOutRequest(publisher, slots, maskedRequest, includeOrtb2);

        return Result.of(Collections.singletonList(makeHttpRequest(request, optOutRequest)), errors);
    }

    private static void validateImp(Imp imp) {
        if (imp.getBanner() == null) {
            throw new PreBidException("optout: imp %s is not banner".formatted(imp.getId()));
        }
    }

    private ExtImpOptout parseImpExt(Imp imp) {
        try {
            return mapper.mapper().convertValue(imp.getExt(), TYPE_REFERENCE).getBidder();
        } catch (IllegalArgumentException e) {
            throw new PreBidException("invalid impression extension: %s".formatted(e.getMessage()));
        }
    }

    private static String validatePublisher(String publisher, String extPublisher, String impId) {
        if (!Strings.CS.equals(publisher, extPublisher)) {
            throw new PreBidException("optout: imp %s has publisher %s, expected %s"
                    .formatted(impId, extPublisher, publisher));
        }
        return publisher;
    }

    private OptoutSlot createSlot(Imp imp, ExtImpOptout extImp) {
        return OptoutSlot.builder()
                .adSlot(extImp.getAdSlot())
                .id(imp.getId())
                .sizes(makeSizes(imp.getBanner()))
                .customs(normalizeCustoms(extImp.getCustoms()))
                .build();
    }

    private static List<AdSize> makeSizes(Banner banner) {
        final AdSize bannerAdSize = banner.getW() != null && banner.getH() != null
                ? AdSize.of(banner.getW(), banner.getH())
                : null;

        return Stream.concat(
                        Stream.ofNullable(bannerAdSize),
                        Stream.ofNullable(banner.getFormat())
                                .flatMap(Collection::stream)
                                .filter(Objects::nonNull)
                                .filter(format -> format.getW() != null && format.getH() != null)
                                .map(format -> AdSize.of(format.getW(), format.getH())))
                .distinct()
                .toList();
    }

    private Map<String, String> normalizeCustoms(ObjectNode customs) {
        if (customs == null) {
            return null;
        }

        final Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, JsonNode> entry : customs.properties()) {
            final String valueAsSting = normalizeCustomValue(entry.getValue());
            if (valueAsSting != null) {
                result.put(entry.getKey(), valueAsSting);
            }
        }

        return result;
    }

    private String normalizeCustomValue(JsonNode value) {
        return switch (value) {
            case ArrayNode array -> StreamUtil.asStream(array.spliterator())
                    .map(item -> item != null && !item.isNull()
                            ? valueAsString(item)
                            : StringUtils.EMPTY)
                    .collect(Collectors.joining(","));
            case null, default -> valueAsString(value);
        };
    }

    private String valueAsString(JsonNode value) {
        return switch (value) {
            case null -> null;
            case NullNode _ -> null;
            case ContainerNode<?> _ -> {
                try {
                    yield mapper.mapper().writeValueAsString(value);
                } catch (JsonProcessingException _) {
                    yield null;
                }
            }
            default -> value.asText();
        };
    }

    private BidRequest maskRequest(BidRequest request) {
        return getGdpr(request) == 0 || isAllowedByConsent(getConsent(request))
                ? request
                : request.toBuilder()
                .user(maskedUser())
                .device(maskDevice(request.getDevice()))
                .build();
    }

    private static int getGdpr(BidRequest request) {
        return Optional.ofNullable(request.getRegs())
                .map(Regs::getGdpr)
                .orElse(1);
    }

    private static String getConsent(BidRequest request) {
        return Optional.ofNullable(request.getUser()).map(User::getConsent).orElse(null);
    }

    private static boolean isAllowedByConsent(String consent) {
        if (StringUtils.isBlank(consent)) {
            return false;
        }

        final TCString tcString = decode(consent);
        return tcString != null
                && tcString.getVersion() > 1
                && tcString.getPurposesConsent().contains(PurposeCode.TWO.code())
                && tcString.getVendorConsent().contains(OPTOUT_VENDOR_ID);
    }

    private static TCString decode(String consent) {
        try {
            return TCString.decode(consent);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private User maskedUser() {
        final ExtUser extUser = ExtUser.builder().build();

        final ObjectNode optoutProperties = mapper.mapper().createObjectNode().put("redacted", true);
        extUser.addProperty("optout", optoutProperties);

        return User.builder().ext(extUser).build();
    }

    private static Device maskDevice(Device device) {
        return device != null
                ? device.toBuilder().ip(null).ipv6(null).build()
                : null;
    }

    private OptoutRequest createOptOutRequest(String publisherId,
                                              List<OptoutSlot> slots,
                                              BidRequest request,
                                              boolean includeOrtb2) {

        return OptoutRequest.builder()
                .publisher(publisherId)
                .slots(slots)
                .cur(makeCurrencySettings(request.getCur()))
                .url(ObjectUtil.getIfNotNull(request.getSite(), Site::getPage))
                .sdkVersion(SDK_VERSION)
                .gdprConsent(getConsent(request))
                .gdpr(getGdpr(request))
                .os(ObjectUtil.getIfNotNull(request.getDevice(), Device::getOs))
                .viewer(makeViewer(request.getUser()))
                .customs(makeRequestCustoms(request))
                .ortb2(includeOrtb2 ? mapper.encodeToString(request) : null)
                .build();
    }

    private static CurrencySettings makeCurrencySettings(List<String> cur) {
        return CurrencySettings.of(CollectionUtils.isNotEmpty(cur) ? cur.getFirst() : DEFAULT_BID_CURRENCY, 1);
    }

    private static Viewer makeViewer(User user) {
        return Optional.ofNullable(user)
                .map(User::getBuyeruid)
                .map(buyerUid -> Viewer.of(buyerUid, MATCHER_NAME))
                .orElse(null);
    }

    private Map<String, String> makeRequestCustoms(BidRequest request) {
        final Map<String, String> requestCustoms = new HashMap<>();

        Optional.ofNullable(request.getSite())
                .map(Site::getExt)
                .map(ExtSite::getData)
                .filter(Predicate.not(ObjectNode::isEmpty))
                .ifPresent(data -> requestCustoms.putAll(normalizeCustoms(data)));

        Optional.ofNullable(request.getApp())
                .map(App::getExt)
                .map(ExtApp::getData)
                .filter(Predicate.not(ObjectNode::isEmpty))
                .ifPresent(data -> requestCustoms.putAll(normalizeCustoms(data)));

        Optional.ofNullable(request.getUser())
                .map(User::getExt)
                .map(ExtUser::getData)
                .filter(Predicate.not(ObjectNode::isEmpty))
                .ifPresent(data -> requestCustoms.putAll(normalizeCustoms(data)));

        return requestCustoms;
    }

    private HttpRequest<OptoutRequest> makeHttpRequest(BidRequest bidRequest, OptoutRequest optOutRequest) {
        return HttpRequest.<OptoutRequest>builder()
                .method(HttpMethod.POST)
                .uri(endpointUrl)
                .headers(makeHeaders(bidRequest))
                .impIds(BidderUtil.impIds(bidRequest))
                .body(mapper.encodeToBytes(optOutRequest))
                .payload(optOutRequest)
                .build();
    }

    private static MultiMap makeHeaders(BidRequest request) {
        final MultiMap headers = HttpUtil.headers();
        final Device device = request.getDevice();
        if (device == null) {
            return headers;
        }

        HttpUtil.addHeaderIfValueIsNotEmpty(headers, X_DEVICE_USER_AGENT_HEADER, device.getUa());
        HttpUtil.addHeaderIfValueIsNotEmpty(
                headers,
                HttpUtil.X_FORWARDED_FOR_HEADER,
                StringUtils.firstNonBlank(device.getIp(), device.getIpv6()));

        return headers;
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<OptoutRequest> httpCall, BidRequest bidRequest) {
        try {
            final List<BidderError> errors = new ArrayList<>();
            final List<OptoutBid> bids = parseOptoutResponse(httpCall.getResponse().getBody());
            return Result.of(extractBids(bids, httpCall.getRequest().getPayload(), errors), errors);
        } catch (DecodeException | PreBidException e) {
            return Result.withError(BidderError.badServerResponse("invalid response: " + e.getMessage()));
        }
    }

    private List<OptoutBid> parseOptoutResponse(String responseBody) {
        final String trimmedBody = StringUtils.trim(responseBody);
        if (trimmedBody.startsWith("{")) {
            return mapper.decodeValue(trimmedBody, OptoutResponse.class).getBids();
        }
        if (trimmedBody.startsWith("[")) {
            return mapper.decodeValue(trimmedBody, OPTOUT_BID_LIST_TYPE_REFERENCE);
        }
        throw new PreBidException(responseBody);
    }

    private static List<BidderBid> extractBids(List<OptoutBid> optoutBids,
                                               OptoutRequest optoutRequest,
                                               List<BidderError> errors) {

        if (optoutBids == null || CollectionUtils.isEmpty(optoutBids)) {
            return Collections.emptyList();
        }

        final Set<String> validImpIds = optoutRequest.getSlots().stream()
                .map(OptoutSlot::getId)
                .collect(Collectors.toSet());

        final String currency = getBidCurrency(optoutBids);

        return optoutBids.stream()
                .filter(Objects::nonNull)
                .filter(bid -> isValidBid(bid, validImpIds, currency, errors))
                .map(OptoutBidder::createBid)
                .map(bid -> BidderBid.of(bid, BidType.banner, currency))
                .toList();
    }

    private static String getBidCurrency(List<OptoutBid> optoutBids) {
        return optoutBids.stream()
                .filter(Objects::nonNull)
                .map(OptoutBid::getCurrency)
                .filter(StringUtils::isNotBlank)
                .findFirst()
                .orElse(null);
    }

    private static boolean isValidBid(OptoutBid bid,
                                      Set<String> validImpIds,
                                      String currency,
                                      List<BidderError> errors) {

        final String impId = bid.getRequestId();
        if (!validImpIds.contains(impId)) {
            errors.add(BidderError.badServerResponse("optout: unknown impression ID %s".formatted(impId)));
            return false;
        }

        if (StringUtils.isBlank(bid.getBidId())) {
            errors.add(BidderError.badServerResponse("optout: missing bid ID for impression %s".formatted(impId)));
            return false;
        }

        final String bidCurrency = bid.getCurrency();
        if (StringUtils.isAnyBlank(bidCurrency, bid.getAd())
                || isNullOrNonPositive(bid.getWidth())
                || isNullOrNonPositive(bid.getHeight())
                || !BidderUtil.isValidPrice(bid.getCpm())) {

            errors.add(BidderError.badServerResponse("optout: invalid bid for impression %s".formatted(impId)));
            return false;
        }

        if (!Strings.CS.equals(currency, bidCurrency)) {
            errors.add(BidderError.badServerResponse(
                    "optout: mixed response currencies (%s and %s)".formatted(currency, bidCurrency)));
            return false;
        }

        return true;
    }

    private static boolean isNullOrNonPositive(Integer value) {
        return value == null || value <= 0;
    }

    private static Bid createBid(OptoutBid optoutBid) {
        return Bid.builder()
                .id(optoutBid.getBidId())
                .impid(optoutBid.getRequestId())
                .price(optoutBid.getCpm())
                .adm(optoutBid.getAd())
                .w(optoutBid.getWidth())
                .h(optoutBid.getHeight())
                .crid(optoutBid.getCreativeId())
                .exp(isNullOrNonPositive(optoutBid.getTtl()) ? DEFAULT_TTL : optoutBid.getTtl())
                .adomain(ObjectUtil.getIfNotNull(optoutBid.getMeta(), Meta::getAdvertiserDomains))
                .ext(optoutBid.getOptOutExt())
                .build();
    }
}
