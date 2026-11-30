package org.prebid.server.bidder.optout;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ContainerNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.net.HttpHeaders;
import com.iab.openrtb.request.Banner;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Regs;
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
import org.prebid.server.proto.openrtb.ext.request.optout.ExtImpOptout;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.HttpUtil;
import org.prebid.server.util.StreamUtil;
import org.prebid.server.util.Uri;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class OptoutBidder implements Bidder<OptoutRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpOptout>> TYPE_REFERENCE = new TypeReference<>() {
    };
    private static final TypeReference<List<OptoutBid>> OPTOUT_BID_LIST_TYPE_REFERENCE = new TypeReference<>() {
    };
    private static final String DEFAULT_BID_CURRENCY = "EUR";
    private static final int DEFAULT_TTL = 300;
    private static final int OPTOUT_VENDOR_ID = 227;
    private static final String MATCHER_NAME = "PREBID";
    private static final String SDK_VERSION = "prebid-server";

    private final Uri endpointUrl;
    private final JacksonMapper mapper;

    public OptoutBidder(String endpointUrl, JacksonMapper mapper) {
        this.endpointUrl = Uri.of(endpointUrl);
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
                if (imp.getBanner() == null) {
                    throw new PreBidException("optout: imp %s is not banner".formatted(imp.getId()));
                }

                final ExtImpOptout extImp = parseImpExt(imp);
                publisher = slots.isEmpty()
                        ? extImp.getPublisher()
                        : validatePublisher(publisher, extImp.getPublisher(), imp.getId());

                slots.add(createSlot(imp, extImp));
                includeOrtb2 = BooleanUtils.isTrue(extImp.getIncludeOrtb2());
            } catch (PreBidException e) {
                errors.add(BidderError.badInput(e.getMessage()));
            }
        }

        if (slots.isEmpty()) {
            return Result.withErrors(errors);
        }

        final String consent = readConsent(request);
        final boolean mayForwardPersonalData = mayForwardPersonalData(request, consent);
        final BidRequest forwardableRequest = makeForwardableORTB2(request, mayForwardPersonalData);

        final OptoutRequest optOutRequest = createOptOutRequest(publisher, slots, consent, request,
                forwardableRequest, mayForwardPersonalData, includeOrtb2);

        final HttpRequest<OptoutRequest> httpRequest = makeHttpRequest(request, optOutRequest, mayForwardPersonalData);
        return Result.of(Collections.singletonList(httpRequest), errors);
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
                .sizes(getSizes(imp.getBanner()))
                .customs(normalizeCustoms(extImp.getCustoms()))
                .build();
    }

    private List<AdSize> getSizes(Banner banner) {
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

    private void mergeExtData(Map<String, String> customs, ObjectNode extData) {
        if (extData.isEmpty()) {
            return;
        }
        customs.putAll(normalizeCustoms(extData));
    }

    private String readConsent(BidRequest request) {
        return Optional.ofNullable(request.getUser()).map(User::getConsent).orElse(null);
    }

    private boolean mayForwardPersonalData(BidRequest request, String consent) {
        if (request == null || request.getRegs() == null || request.getRegs().getGdpr() == null) {
            return false;
        }

        if (request.getRegs().getGdpr() == 0) {
            return true;
        }
        if (StringUtils.isBlank(consent)) {
            return false;
        }
        final TCString tcString = decode(consent);
        if (tcString == null || tcString.getVersion() != 2) {
            return false;
        }
        return tcString.getPurposesConsent().contains(PurposeCode.TWO.code())
                && tcString.getVendorConsent().contains(OPTOUT_VENDOR_ID);
    }

    private static TCString decode(String consent) {
        try {
            return TCString.decode(consent);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private BidRequest makeForwardableORTB2(BidRequest request, boolean allowPersonalData) {
        if (!allowPersonalData) {
            final ObjectNode optoutProperties = mapper.mapper().createObjectNode().put("redacted", true);
            request.getUser().getExt().addProperty("optout", optoutProperties);

            final Device device = request.getDevice();
            return request.toBuilder()
                    .device(makeForwardableDeviceORTB2(device))
                    .build();
        }
        return request;
    }

    private Device makeForwardableDeviceORTB2(Device device) {
        if (device != null) {
            String ip = device.getIp();
            String ipv6 = device.getIpv6();

            if (ip != null && !ip.isEmpty()) {
                ip = "";
            }
            if (ipv6 != null && !ipv6.isEmpty()) {
                ipv6 = "";
            }
            return device.toBuilder()
                    .ip(ip)
                    .ipv6(ipv6)
                    .build();
        }
        return null;
    }

    private OptoutRequest createOptOutRequest(String publisherId,
                                              List<OptoutSlot> slots,
                                              String consent,
                                              BidRequest originRequest,
                                              BidRequest forwardableRequest,
                                              boolean mayForwardPersonalData,
                                              boolean includeOrtb2) {

        return OptoutRequest.builder()
                .publisher(publisherId)
                .slots(slots)
                .cur(getCurrencySettings(originRequest))
                .url(originRequest.getSite() != null ? originRequest.getSite().getPage() : "")
                .sdkVersion(SDK_VERSION)
                .gdprConsent(consent)
                .gdpr(getGdpr(originRequest))
                .os(getDeviceOS(forwardableRequest))
                .viewer(getViewer(forwardableRequest, mayForwardPersonalData))
                .customs(getRequestCustomsData(originRequest, mayForwardPersonalData))
                .ortb2(getOrtb2(forwardableRequest, includeOrtb2))
                .build();
    }

    private static CurrencySettings getCurrencySettings(BidRequest request) {
        final String currency = CollectionUtils.isNotEmpty(request.getCur())
                ? request.getCur().getFirst()
                : DEFAULT_BID_CURRENCY;

        return CurrencySettings.of(currency, 1);
    }

    private Viewer getViewer(BidRequest forwardableRequest, boolean mayForwardPersonalData) {
        if (mayForwardPersonalData && forwardableRequest.getUser() != null
                && StringUtils.isNotBlank(forwardableRequest.getUser().getBuyeruid())) {
            return Viewer.of(forwardableRequest.getUser().getBuyeruid(), MATCHER_NAME);
        }
        return null;
    }

    private int getGdpr(BidRequest request) {
        return Optional.ofNullable(request.getRegs())
                .map(Regs::getGdpr)
                .filter(gdpr -> gdpr.equals(0))
                .orElse(1);
    }

    private Map<String, String> getRequestCustomsData(BidRequest request, boolean mayForwardPersonalData) {
        final Map<String, String> requestCustoms = new HashMap<>();
        if (request.getSite() != null && request.getSite().getExt() != null) {
            mergeExtData(requestCustoms, request.getSite().getExt().getData());
        }
        if (request.getApp() != null && request.getApp().getExt() != null) {
            mergeExtData(requestCustoms, request.getApp().getExt().getData());
        }
        if (mayForwardPersonalData && request.getUser() != null && request.getUser().getExt() != null) {
            mergeExtData(requestCustoms, request.getUser().getExt().getData());
        }
        return requestCustoms;
    }

    private String getDeviceOS(BidRequest forwardableRequest) {
        if (forwardableRequest.getDevice() != null) {
            return forwardableRequest.getDevice().getOs();
        }
        return null;
    }

    private String getOrtb2(BidRequest forwardableRequest, boolean includeOrtb2) {
        return includeOrtb2 ? mapper.encodeToString(forwardableRequest) : null;
    }

    private HttpRequest<OptoutRequest> makeHttpRequest(BidRequest bidRequest,
                                                       OptoutRequest optOutRequest,
                                                       boolean mayForwardPersonalData) {

        return HttpRequest.<OptoutRequest>builder()
                .method(HttpMethod.POST)
                .uri(this.endpointUrl.toString())
                .impIds(BidderUtil.impIds(bidRequest))
                .headers(makeHeaders(bidRequest, mayForwardPersonalData))
                .payload(optOutRequest)
                .body(mapper.encodeToBytes(optOutRequest))
                .build();
    }

    private static MultiMap makeHeaders(BidRequest request, boolean mayForwardPersonalData) {
        final Device device = request.getDevice();
        final MultiMap headers = HttpUtil.headers();
        headers.add(HttpHeaders.CONTENT_TYPE, "application/json");

        if (device != null) {
            if (StringUtils.isNotBlank(device.getUa())) {
                headers.add("X-Device-User-Agent", device.getUa());
            }
            if (mayForwardPersonalData) {
                String ip = device.getIp();
                if (StringUtils.isBlank(ip)) {
                    ip = device.getIpv6();
                }
                if (StringUtils.isNotBlank(ip)) {
                    headers.add(HttpHeaders.X_FORWARDED_FOR, ip);
                }
            }
        }
        return headers;
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<OptoutRequest> httpCall, BidRequest bidRequest) {
        try {
            final List<OptoutSlot> slots = httpCall.getRequest().getPayload().getSlots();
            if (slots == null || slots.isEmpty()) {
                return Result.withError(BidderError.badServerResponse("optout: outgoing request has no slots"));
            }

            final List<BidderError> errors = new ArrayList<>();
            final List<BidderBid> bidderBids = new ArrayList<>();
            final Set<String> validImpIDs = slots.stream().map(OptoutSlot::getId).collect(Collectors.toSet());
            final List<OptoutBid> bids = parseOptoutResponse(httpCall.getResponse().getBody());
            String currency = "";

            for (OptoutBid optoutBid : bids) {
                if (!validImpIDs.contains(optoutBid.getRequestId())) {
                    errors.add(BidderError.badServerResponse(
                            "optout: unknown impression ID %s".formatted(optoutBid.getRequestId())));
                    continue;
                }

                if (isBidInvalid(optoutBid)) {
                    errors.add(BidderError.badServerResponse(
                            "optout: invalid bid for impression %s".formatted(optoutBid.getRequestId())));
                    continue;
                }

                if (StringUtils.isBlank(optoutBid.getBidId())) {
                    errors.add(BidderError.badServerResponse(
                            "optout: missing bid ID for impression %s".formatted(optoutBid.getRequestId())));
                    continue;
                }

                final String currencyFromBid = optoutBid.getCurrency();
                if (StringUtils.isNotBlank(currency) && !currency.equals(currencyFromBid)) {
                    errors.add(BidderError.badServerResponse(
                            "optout: mixed response currencies (%s and %s)".formatted(currency, currencyFromBid)));
                    continue;
                }
                currency = optoutBid.getCurrency();

                bidderBids.add(createBidderBid(optoutBid));
            }

            return Result.of(bidderBids, errors);
        } catch (DecodeException | PreBidException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private List<OptoutBid> parseOptoutResponse(String responseBody) {
        try {
            final List<OptoutBid> optoutBids = mapper.decodeValue(responseBody, OptoutResponse.class).getBids();
            if (optoutBids == null || optoutBids.isEmpty()) {
                return mapper.decodeValue(responseBody, OPTOUT_BID_LIST_TYPE_REFERENCE);
            }
            return optoutBids;
        } catch (IllegalArgumentException | DecodeException e) {
            try {
                final List<OptoutBid> optoutBids = mapper.decodeValue(responseBody, OPTOUT_BID_LIST_TYPE_REFERENCE);
                if (optoutBids == null) {
                    throw new PreBidException("optout: DSP response is missing bids array");
                }
                return optoutBids;
            } catch (DecodeException ex) {
                throw new PreBidException("optout: invalid response JSON: %s".formatted(e.getMessage()));
            }
        }
    }

    private boolean isBidInvalid(OptoutBid bid) {
        return StringUtils.isBlank(bid.getCurrency()) || StringUtils.isBlank(bid.getAd()) || bid.getWidth() <= 0
                || bid.getHeight() <= 0 || bid.getCpm() == null || bid.getCpm().compareTo(BigDecimal.ZERO) <= 0;
    }

    private BidderBid createBidderBid(OptoutBid optoutBid) {
        final Bid bid = Bid.builder()
                .id(optoutBid.getBidId())
                .impid(optoutBid.getRequestId())
                .price(optoutBid.getCpm())
                .adm(optoutBid.getAd())
                .w(optoutBid.getWidth())
                .h(optoutBid.getHeight())
                .crid(optoutBid.getCreativeId())
                .exp(getTtl(optoutBid))
                .ext(getOptoutBidExt(optoutBid))
                .build();

        return BidderBid.of(bid, BidType.banner, getBidCurrency(optoutBid.getCurrency()));
    }

    private ObjectNode getOptoutBidExt(OptoutBid optoutBid) {
        if (optoutBid.getOptOutExt() != null && !optoutBid.getOptOutExt().isEmpty()) {
            return optoutBid.getOptOutExt();
        }
        return null;
    }

    private Integer getTtl(OptoutBid optoutBid) {
        final Integer ttl = optoutBid.getTtl();
        if (ttl == null || ttl <= 0) {
            return DEFAULT_TTL;
        }
        return ttl;
    }

    private String getBidCurrency(String currency) {
        if (StringUtils.isBlank(currency)) {
            return DEFAULT_BID_CURRENCY;
        }
        return currency;
    }
}
