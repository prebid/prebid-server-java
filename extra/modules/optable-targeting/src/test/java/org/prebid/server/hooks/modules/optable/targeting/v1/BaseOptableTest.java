package org.prebid.server.hooks.modules.optable.targeting.v1;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.iab.gpp.encoder.GppModel;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.Data;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Eid;
import com.iab.openrtb.request.Geo;
import com.iab.openrtb.request.Imp;
import com.iab.openrtb.request.Segment;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.Uid;
import com.iab.openrtb.request.User;
import com.iab.openrtb.response.Bid;
import com.iab.openrtb.response.BidResponse;
import com.iab.openrtb.response.SeatBid;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpHeaders;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.io.IOUtils;
import org.prebid.server.activity.infrastructure.ActivityInfrastructure;
import org.prebid.server.auction.gpp.model.GppContext;
import org.prebid.server.auction.model.AuctionContext;
import org.prebid.server.auction.model.TimeoutContext;
import org.prebid.server.execution.timeout.Timeout;
import org.prebid.server.hooks.modules.optable.targeting.model.EnrichmentStatus;
import org.prebid.server.hooks.modules.optable.targeting.model.ModuleContext;
import org.prebid.server.hooks.modules.optable.targeting.model.Query;
import org.prebid.server.hooks.modules.optable.targeting.model.config.CacheProperties;
import org.prebid.server.hooks.modules.optable.targeting.model.config.OptableTargetingProperties;
import org.prebid.server.hooks.modules.optable.targeting.model.openrtb.Audience;
import org.prebid.server.hooks.modules.optable.targeting.model.openrtb.AudienceId;
import org.prebid.server.hooks.modules.optable.targeting.model.openrtb.Ortb2;
import org.prebid.server.hooks.modules.optable.targeting.model.openrtb.TargetingResult;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.json.JsonMerger;
import org.prebid.server.json.ObjectMapperProvider;
import org.prebid.server.model.CaseInsensitiveMultiMap;
import org.prebid.server.model.HttpRequestContext;
import org.prebid.server.privacy.gdpr.model.TcfContext;
import org.prebid.server.privacy.model.Privacy;
import org.prebid.server.privacy.model.PrivacyContext;
import org.prebid.server.proto.openrtb.ext.request.ExtUser;
import org.prebid.server.settings.model.Account;
import org.prebid.server.vertx.httpclient.model.HttpClientResponse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

public abstract class BaseOptableTest {

    protected final ObjectMapper mapper = ObjectMapperProvider.mapper();

    protected final JsonMerger jsonMerger = new JsonMerger(new JacksonMapper(mapper));

    protected ModuleContext givenModuleContext() {
        return givenModuleContext(null);
    }

    protected ModuleContext givenModuleContext(List<Audience> audiences) {
        final ModuleContext moduleContext = new ModuleContext();
        moduleContext.setTargeting(audiences);
        moduleContext.setEnrichRequestStatus(EnrichmentStatus.success());

        return moduleContext;
    }

    protected ModuleContext givenModuleContext(List<Audience> audiences,
                                               Future<TargetingResult> optableTargetingCall) {

        return givenModuleContext(null, audiences, optableTargetingCall);
    }

    protected ModuleContext givenModuleContext(OptableTargetingProperties properties,
                                               List<Audience> audiences,
                                               Future<TargetingResult> optableTargetingCall) {

        final ModuleContext moduleContext = givenModuleContext(audiences);
        moduleContext.setOptableTargetingCall(optableTargetingCall);
        moduleContext.setOptableTargetingProperties(properties);
        return moduleContext;
    }

    protected Eid givenId5Eid(String refValue) {
        final ObjectNode uidExt = mapper.createObjectNode();
        uidExt.set("optable", mapper.createObjectNode().set("ref", TextNode.valueOf(refValue)));
        return Eid.builder()
                .source("id5-sync.com")
                .inserter("optable.co")
                .uids(List.of(Uid.builder().id("id").ext(uidExt).build()))
                .build();
    }

    protected ObjectNode givenRefsObject(String refValue, String signature) {
        final ObjectNode refs = mapper.createObjectNode();
        refs.set(refValue, mapper.createObjectNode().set("signature", TextNode.valueOf(signature)));
        return refs;
    }

    protected AuctionContext givenAuctionContext(ActivityInfrastructure activityInfrastructure,
                                                 Timeout timeout,
                                                 Account account) {
        final GppModel gppModel = new GppModel();
        final TcfContext tcfContext = TcfContext.builder().build();
        final GppContext gppContext = new GppContext(
                GppContext.Scope.of(gppModel, Set.of(1)),
                GppContext.Regions.builder().build());

        return AuctionContext.builder()
                .httpRequest(givenHttpRequestContext())
                .bidRequest(givenBidRequest())
                .account(account)
                .activityInfrastructure(activityInfrastructure)
                .privacyContext(PrivacyContext.of(Privacy.builder().build(), tcfContext, "8.8.8.8"))
                .gppContext(gppContext)
                .timeoutContext(TimeoutContext.of(0, timeout, 1))
                .build();
    }

    protected AuctionContext givenAuctionContext(ActivityInfrastructure activityInfrastructure, Timeout timeout) {
        return givenAuctionContext(activityInfrastructure, timeout, null);
    }

    protected HttpRequestContext givenHttpRequestContext() {
        return givenHttpRequestContext(null);
    }

    protected HttpRequestContext givenHttpRequestContext(Map<String, String> headers) {
        return HttpRequestContext.builder()
                .headers(givenHeaders(headers))
                .build();
    }

    protected CaseInsensitiveMultiMap givenHeaders(Map<String, String> headers) {
        if (MapUtils.isEmpty(headers)) {
            return CaseInsensitiveMultiMap.empty();
        }

        final CaseInsensitiveMultiMap.Builder builder = CaseInsensitiveMultiMap.builder();
        for (Map.Entry<String, String> entry: headers.entrySet()) {
            builder.add(entry.getKey(), entry.getValue());
        }

        return builder.build();
    }

    protected BidRequest givenBidRequest() {
        return givenBidRequestWithUserEids(null);
    }

    protected static BidRequest givenBidRequest(UnaryOperator<BidRequest.BidRequestBuilder> bidRequestCustomizer) {
        return bidRequestCustomizer.apply(BidRequest.builder().id("requestId").site(Site.builder().build())).build();
    }

    protected BidRequest givenBidRequestWithUserEids(List<Eid> eids) {
        return BidRequest.builder()
                .user(givenUser(eids))
                .device(givenDevice())
                .site(Site.builder().build())
                .cur(List.of("USD"))
                .build();
    }

    protected BidRequest givenBidRequestWithUser(User user) {
        return BidRequest.builder()
                .user(user)
                .device(givenDevice())
                .site(Site.builder().build())
                .cur(List.of("USD"))
                .build();
    }

    protected BidRequest givenBidRequestWithUserData(List<Data> data) {
        return BidRequest.builder()
                .user(givenUserWithData(data))
                .device(givenDevice())
                .site(Site.builder().build())
                .cur(List.of("USD"))
                .build();
    }

    protected static Imp givenImp(UnaryOperator<Imp.ImpBuilder> impCustomizer) {
        return impCustomizer.apply(Imp.builder()).build();
    }

    protected ObjectNode givenPrebidBidderExt(String... bidders) {
        final ObjectNode prebidNode = mapper.createObjectNode();
        prebidNode.set("bidder", givenBidderNode(bidders));
        final ObjectNode ext = mapper.createObjectNode();
        ext.set("prebid", prebidNode);
        return ext;
    }

    protected ObjectNode givenStoredImpExt() {
        final ObjectNode prebidNode = mapper.createObjectNode();
        prebidNode.putObject("storedrequest").put("id", "storedImpId");
        final ObjectNode ext = mapper.createObjectNode();
        ext.set("prebid", prebidNode);
        return ext;
    }

    protected ObjectNode givenResolvedStoredImpExt(String... bidders) {
        final ObjectNode prebidNode = mapper.createObjectNode();
        prebidNode.set("bidder", givenBidderNode(bidders));
        prebidNode.putObject("storedrequest").put("id", "storedImpId");
        final ObjectNode ext = mapper.createObjectNode();
        ext.set("prebid", prebidNode);
        return ext;
    }

    protected ObjectNode givenBidderNode(String... bidders) {
        final ObjectNode bidderNode = mapper.createObjectNode();
        for (String bidder : bidders) {
            bidderNode.put(bidder, "value");
        }
        return bidderNode;
    }

    protected BidResponse givenBidResponse() {
        final ObjectNode targetingNode = mapper.createObjectNode();
        targetingNode.set("attribute1", TextNode.valueOf("value1"));
        targetingNode.set("attribute2", TextNode.valueOf("value1"));
        final ObjectNode bidderNode = mapper.createObjectNode();
        bidderNode.set("targeting", targetingNode);
        final ObjectNode bidExtNode = mapper.createObjectNode();
        bidExtNode.set("prebid", bidderNode);

        return BidResponse.builder()
                .seatbid(List.of(SeatBid.builder()
                        .bid(List.of(Bid.builder().ext(bidExtNode).build()))
                        .build()))
                .build();
    }

    protected TargetingResult givenTargetingResultWithEids(List<Eid> eids) {
        return givenTargetingResult(eids, null);
    }

    protected TargetingResult givenTargetingResultWithData(List<Data> data) {
        return givenTargetingResult(null, data);
    }

    protected TargetingResult givenTargetingResult() {
        return givenTargetingResult(
                List.of(Eid.builder()
                        .source("source")
                        .uids(List.of(Uid.builder().id("id").build()))
                        .build()),
                List.of(Data.builder()
                        .id("id")
                        .segment(List.of(Segment.builder().id("id").build()))
                        .build()));
    }

    protected TargetingResult givenTargetingResult(List<Eid> eids, List<Data> data) {
        return givenTargetingResult(eids, data, null);
    }

    protected TargetingResult givenTargetingResult(List<Eid> eids, List<Data> data, ObjectNode refs) {
        return new TargetingResult(
                List.of(new Audience(
                        "provider",
                        List.of(new AudienceId("id")),
                        "keyspace",
                        1)),
                new Ortb2(new org.prebid.server.hooks.modules.optable.targeting.model.openrtb.User(eids, data)),
                refs);
    }

    protected TargetingResult givenEmptyTargetingResult() {
        return new TargetingResult(Collections.emptyList(), new Ortb2(null), null);
    }

    protected User givenUser() {
        return givenUser(null, optable -> optable);
    }

    protected User givenUser(UnaryOperator<ObjectNode> optableCustomizer) {
        return givenUser(null, optableCustomizer);
    }

    protected User givenUser(List<Eid> eids) {
        return givenUser(eids, optable -> optable);
    }

    protected User givenUser(List<Eid> eids, UnaryOperator<ObjectNode> optableCustomizer) {
        final ObjectNode optable = mapper.createObjectNode();
        optable.set("email", TextNode.valueOf("email"));
        optable.set("phone", TextNode.valueOf("phone"));
        optable.set("zip", TextNode.valueOf("zip"));
        optable.set("vid", TextNode.valueOf("vid"));
        optableCustomizer.apply(optable);

        final ExtUser extUser = ExtUser.builder().build();
        extUser.addProperty("optable", optable);

        return User.builder()
                .eids(eids)
                .geo(Geo.builder().country("country-u").region("region-u").build())
                .ext(extUser)
                .build();
    }

    protected User givenUserWithData(List<Data> data) {
        return User.builder()
                .data(data)
                .build();
    }

    protected Device givenDevice() {
        return Device.builder().geo(Geo.builder().country("country-d").region("region-d").build()).build();
    }

    protected HttpClientResponse givenSuccessHttpResponse(String fileName) {
        final MultiMap headers = HttpHeaders.headers().add("Content-Type", "application/json");
        return HttpClientResponse.of(HttpResponseStatus.OK.code(), headers, givenBodyFromFile(fileName));
    }

    protected HttpClientResponse givenFailHttpResponse(String fileName) {
        return givenFailHttpResponse(HttpResponseStatus.BAD_REQUEST.code(), fileName);
    }

    protected HttpClientResponse givenFailHttpResponse(int statusCode, String fileName) {
        return HttpClientResponse.of(statusCode, null, givenBodyFromFile(fileName));
    }

    protected String givenBodyFromFile(String fileName) {
        try (InputStream inputStream = Files.newInputStream(Paths.get("src/test/resources/" + fileName))) {
            return IOUtils.toString(inputStream, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    protected OptableTargetingProperties givenOptableTargetingProperties(boolean enableCache) {
        return givenOptableTargetingProperties("key", "accountId", "origin", enableCache);
    }

    protected OptableTargetingProperties givenOptableTargetingProperties(String key, boolean enableCache) {
        return givenOptableTargetingProperties(key, "accountId", "origin", enableCache);
    }

    protected OptableTargetingProperties givenOptableTargetingProperties(String key,
                                                                         String tenant,
                                                                         String origin,
                                                                         boolean enableCache) {
        final CacheProperties cacheProperties = new CacheProperties();
        cacheProperties.setEnabled(enableCache);

        final OptableTargetingProperties optableTargetingProperties = new OptableTargetingProperties();
        optableTargetingProperties.setApiEndpoint("endpoint");
        optableTargetingProperties.setTenant(tenant);
        optableTargetingProperties.setOrigin(origin);
        optableTargetingProperties.setApiKey(key);
        optableTargetingProperties.setPpidMapping(Map.of("c", "id"));
        optableTargetingProperties.setAdserverTargeting(true);
        optableTargetingProperties.setEnrichWeb(true);
        optableTargetingProperties.setTimeout(100L);
        optableTargetingProperties.setCache(cacheProperties);

        return optableTargetingProperties;
    }

    protected Query givenQuery() {
        return Query.of("?que", "r", "y", "");
    }

    protected ObjectNode givenAccountConfig(String key, String tenant, String origin, boolean cacheEnabled) {
        return mapper.valueToTree(givenOptableTargetingProperties(key, tenant, origin, cacheEnabled));
    }
}
