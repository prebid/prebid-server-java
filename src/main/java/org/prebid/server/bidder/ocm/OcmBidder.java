package org.prebid.server.bidder.ocm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Publisher;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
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
import org.prebid.server.proto.openrtb.ext.request.ExtPublisher;
import org.prebid.server.proto.openrtb.ext.request.ocm.ExtImpOcm;
import org.prebid.server.proto.openrtb.ext.response.BidType;
import org.prebid.server.proto.openrtb.ext.response.ExtBidPrebid;
import org.prebid.server.proto.openrtb.ext.response.ExtBidPrebidVideo;
import org.prebid.server.util.BidderUtil;
import org.prebid.server.util.HttpUtil;
import org.prebid.server.util.ObjectUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class OcmBidder implements Bidder<BidRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpOcm>> OCM_EXT_TYPE_REFERENCE = new TypeReference<>() {
    };

    private static final String BIDDER_FIELD = "bidder";
    private static final String PREBID_FIELD = "prebid";
    private static final String STORED_REQUEST_FIELD = "storedrequest";
    private static final String ID_FIELD = "id";
    private static final String DEFAULT_CURRENCY = "USD";
    private static final long DEFAULT_TMAX_BUFFER_MS = 250L;

    private static final Set<BidType> SUPPORTED_BID_TYPES = Set.of(BidType.banner, BidType.video, BidType.xNative);

    private final String endpointUrl;
    private final JacksonMapper mapper;

    public OcmBidder(String endpointUrl, JacksonMapper mapper) {
        this.endpointUrl = HttpUtil.validateUrl(Objects.requireNonNull(endpointUrl));
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest request) {
        final List<Imp> modifiedImps = new ArrayList<>();
        String publisherId = null;
        Integer tmaxBufferMs = null;

        for (Imp imp : request.getImp()) {
            try {
                final ExtImpOcm extImpOcm = parseImpExt(imp);
                validateImpExt(extImpOcm, imp.getId());
                publisherId = resolvePublisherId(publisherId, extImpOcm.getPublisherId(), imp.getId());
                tmaxBufferMs = ObjectUtils.max(tmaxBufferMs, extImpOcm.getTmaxBufferMs());
                modifiedImps.add(modifyImp(imp, extImpOcm.getPlacementId()));
            } catch (PreBidException e) {
                return Result.withError(BidderError.badInput(e.getMessage()));
            }
        }

        final long bufferMs = tmaxBufferMs != null ? tmaxBufferMs : DEFAULT_TMAX_BUFFER_MS;
        final BidRequest modifiedRequest = modifyBidRequest(request, publisherId, bufferMs, modifiedImps);
        return Result.withValue(BidderUtil.defaultRequest(modifiedRequest, endpointUrl, mapper));
    }

    private ExtImpOcm parseImpExt(Imp imp) {
        try {
            return mapper.mapper().convertValue(imp.getExt(), OCM_EXT_TYPE_REFERENCE).getBidder();
        } catch (IllegalArgumentException e) {
            throw new PreBidException("Error parsing imp.ext for impression " + imp.getId());
        }
    }

    private static void validateImpExt(ExtImpOcm extImpOcm, String impId) {
        if (StringUtils.isBlank(extImpOcm.getPublisherId())) {
            throw new PreBidException("imp %s: publisherId is required and must not be blank".formatted(impId));
        }
        if (StringUtils.isBlank(extImpOcm.getPlacementId())) {
            throw new PreBidException("imp %s: placementId is required and must not be blank".formatted(impId));
        }
    }

    private static String resolvePublisherId(String publisherId, String impPublisherId, String impId) {
        if (publisherId == null) {
            return impPublisherId;
        }
        if (!publisherId.equals(impPublisherId)) {
            throw new PreBidException(
                    "imp %s: all impressions must share the same publisherId, found \"%s\" and \"%s\""
                            .formatted(impId, impPublisherId, publisherId));
        }
        return publisherId;
    }

    private static Imp modifyImp(Imp imp, String placementId) {
        final ObjectNode modifiedImpExt = imp.getExt().deepCopy();
        modifiedImpExt.remove(BIDDER_FIELD);
        getOrCreateObject(modifiedImpExt, PREBID_FIELD)
                .putObject(STORED_REQUEST_FIELD)
                .put(ID_FIELD, placementId);

        return imp.toBuilder().ext(modifiedImpExt).build();
    }

    private static ObjectNode getOrCreateObject(ObjectNode parent, String field) {
        final JsonNode child = parent.get(field);
        return child != null && child.isObject() ? (ObjectNode) child : parent.putObject(field);
    }

    private static BidRequest modifyBidRequest(BidRequest request,
                                               String publisherId,
                                               long tmaxBufferMs,
                                               List<Imp> modifiedImps) {

        return request.toBuilder()
                .imp(modifiedImps)
                .tmax(reduceTmax(request.getTmax(), tmaxBufferMs))
                .site(modifySite(request.getSite(), publisherId))
                .app(modifyApp(request.getApp(), publisherId))
                .build();
    }

    private static Long reduceTmax(Long tmax, long bufferMs) {
        if (tmax == null || tmax <= 0) {
            return tmax;
        }
        return Math.min(Math.max(tmax - bufferMs, bufferMs), tmax);
    }

    private static Site modifySite(Site site, String publisherId) {
        return site != null
                ? site.toBuilder().publisher(modifyPublisher(site.getPublisher(), publisherId)).build()
                : null;
    }

    private static App modifyApp(App app, String publisherId) {
        return app != null
                ? app.toBuilder().publisher(modifyPublisher(app.getPublisher(), publisherId)).build()
                : null;
    }

    private static Publisher modifyPublisher(Publisher publisher, String publisherId) {
        return Optional.ofNullable(publisher)
                .map(Publisher::toBuilder)
                .orElseGet(Publisher::builder)
                .id(publisherId)
                .ext(withoutParentAccount(ObjectUtil.getIfNotNull(publisher, Publisher::getExt)))
                .build();
    }

    private static ExtPublisher withoutParentAccount(ExtPublisher publisherExt) {
        if (publisherExt == null || publisherExt.getPrebid() == null) {
            return publisherExt;
        }

        final Map<String, JsonNode> properties = publisherExt.getProperties();
        if (properties.isEmpty()) {
            return null;
        }

        final ExtPublisher modifiedPublisherExt = ExtPublisher.empty();
        modifiedPublisherExt.addProperties(properties);
        return modifiedPublisherExt;
    }

    @Override
    public Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
        try {
            final BidResponse bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
            final List<BidderError> errors = new ArrayList<>();
            final List<BidderBid> bids = extractBids(bidResponse, errors);
            return Result.of(bids, errors);
        } catch (DecodeException e) {
            return Result.withError(BidderError.badServerResponse(e.getMessage()));
        }
    }

    private List<BidderBid> extractBids(BidResponse bidResponse, List<BidderError> errors) {
        if (bidResponse == null || CollectionUtils.isEmpty(bidResponse.getSeatbid())) {
            return Collections.emptyList();
        }

        final String currency = StringUtils.defaultIfBlank(bidResponse.getCur(), DEFAULT_CURRENCY);
        return bidResponse.getSeatbid().stream()
                .filter(Objects::nonNull)
                .map(SeatBid::getBid)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .map(bid -> makeBidderBid(bid, currency, errors))
                .filter(Objects::nonNull)
                .toList();
    }

    private BidderBid makeBidderBid(Bid bid, String currency, List<BidderError> errors) {
        final ExtBidPrebid extBidPrebid = parseBidExtPrebid(bid);

        final BidType bidType;
        try {
            bidType = resolveBidType(bid, extBidPrebid);
        } catch (PreBidException e) {
            errors.add(BidderError.badServerResponse(e.getMessage()));
            return null;
        }

        return BidderBid.builder()
                .bid(bid)
                .type(bidType)
                .bidCurrency(currency)
                .videoInfo(videoInfo(bidType, extBidPrebid))
                .build();
    }

    private ExtBidPrebid parseBidExtPrebid(Bid bid) {
        final ObjectNode bidExt = bid.getExt();
        final JsonNode prebidNode = bidExt != null ? bidExt.get(PREBID_FIELD) : null;
        if (prebidNode == null || !prebidNode.isObject()) {
            return null;
        }

        try {
            return mapper.mapper().treeToValue(prebidNode, ExtBidPrebid.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static BidType resolveBidType(Bid bid, ExtBidPrebid extBidPrebid) {
        final Integer mtype = bid.getMtype();
        if (mtype == null || mtype == 0) {
            return Optional.ofNullable(extBidPrebid)
                    .map(ExtBidPrebid::getType)
                    .filter(SUPPORTED_BID_TYPES::contains)
                    .orElseThrow(() -> new PreBidException(
                            "unable to determine media type for bid \"%s\": no mtype and no ext.prebid.type"
                                    .formatted(bid.getId())));
        }

        return switch (mtype) {
            case 1 -> BidType.banner;
            case 2 -> BidType.video;
            case 4 -> BidType.xNative;
            default -> throw new PreBidException(
                    "unsupported mtype %d for bid \"%s\"".formatted(mtype, bid.getId()));
        };
    }

    private static ExtBidPrebidVideo videoInfo(BidType bidType, ExtBidPrebid extBidPrebid) {
        return bidType == BidType.video
                ? ObjectUtil.getIfNotNull(extBidPrebid, ExtBidPrebid::getVideo)
                : null;
    }
}
