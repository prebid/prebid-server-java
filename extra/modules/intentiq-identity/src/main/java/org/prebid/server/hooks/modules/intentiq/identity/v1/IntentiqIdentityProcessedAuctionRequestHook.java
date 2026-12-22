package org.prebid.server.hooks.modules.intentiq.identity.v1;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.iab.openrtb.request.App;
import com.iab.openrtb.request.BidRequest;
import com.iab.openrtb.request.BrandVersion;
import com.iab.openrtb.request.Device;
import com.iab.openrtb.request.Eid;
import com.iab.openrtb.request.Regs;
import com.iab.openrtb.request.Site;
import com.iab.openrtb.request.Uid;
import com.iab.openrtb.request.User;
import com.iab.openrtb.request.UserAgent;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import lombok.Value;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.ListUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.prebid.server.activity.Activity;
import org.prebid.server.hooks.execution.v1.InvocationResultImpl;
import org.prebid.server.hooks.execution.v1.auction.AuctionRequestPayloadImpl;
import org.prebid.server.hooks.modules.intentiq.identity.cache.CacheKey;
import org.prebid.server.hooks.modules.intentiq.identity.cache.CacheResult;
import org.prebid.server.hooks.modules.intentiq.identity.cache.IdentityCache;
import org.prebid.server.hooks.modules.intentiq.identity.cache.KeyType;
import org.prebid.server.hooks.modules.intentiq.identity.metric.IntentiqIdentityMetrics;
import org.prebid.server.hooks.modules.intentiq.identity.model.IntentiqIdentityModuleContext;
import org.prebid.server.hooks.modules.intentiq.identity.model.RequestPartnerContext;
import org.prebid.server.hooks.modules.intentiq.identity.model.config.IntentiqIdentityProperties;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ActivityControls;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.ConfigResolver;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.FirstPartyKeyExtractor;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.HookTrace;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.IiqParam;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.PartnerIdResolver;
import org.prebid.server.hooks.modules.intentiq.identity.v1.core.PrivacySignals;
import org.prebid.server.hooks.v1.InvocationAction;
import org.prebid.server.hooks.v1.InvocationResult;
import org.prebid.server.hooks.v1.InvocationStatus;
import org.prebid.server.hooks.v1.PayloadUpdate;
import org.prebid.server.hooks.v1.auction.AuctionInvocationContext;
import org.prebid.server.hooks.v1.auction.AuctionRequestPayload;
import org.prebid.server.hooks.v1.auction.ProcessedAuctionRequestHook;
import org.prebid.server.json.JacksonMapper;
import org.prebid.server.log.ConditionalLogger;
import org.prebid.server.log.Logger;
import org.prebid.server.log.LoggerFactory;
import org.prebid.server.util.HttpUtil;
import org.prebid.server.vertx.httpclient.HttpClient;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class IntentiqIdentityProcessedAuctionRequestHook implements ProcessedAuctionRequestHook {

    public static final String CODE = "intentiq-identity-processed-auction-request-hook";

    private static final Logger logger =
            LoggerFactory.getLogger(IntentiqIdentityProcessedAuctionRequestHook.class);
    private static final ConditionalLogger conditionalLogger = new ConditionalLogger(logger);
    private static final double LOG_SAMPLING_RATE = 0.01;

    private static final String IIQ_SOURCE = "intentiq.com";

    private static final String SOURCE_PBJV = "pbjv";

    private static final String GDPR_CONSENT_HEADER = "gdpr-consent";

    private static final Integer HIGH_ENTROPY_SUA_SOURCE = 2;

    private static final long DEFAULT_TIMEOUT_MS = 1000L;

    private final ConfigResolver configResolver;
    private final HttpClient httpClient;
    private final ActivityControls activityControls;
    private final JacksonMapper mapper;
    private final Vertx vertx;
    private final IdentityCache cache;
    private final FirstPartyKeyExtractor keyExtractor;
    private final IntentiqIdentityMetrics metrics;
    private final Map<String, Future<Resolution>> inFlightByKey = new ConcurrentHashMap<>();

    public IntentiqIdentityProcessedAuctionRequestHook(ConfigResolver configResolver,
                                                       HttpClient httpClient,
                                                       JacksonMapper mapper,
                                                       Vertx vertx,
                                                       IdentityCache cache,
                                                       FirstPartyKeyExtractor keyExtractor,
                                                       IntentiqIdentityMetrics metrics,
                                                       ActivityControls activityControls) {

        this.configResolver = Objects.requireNonNull(configResolver);
        this.httpClient = Objects.requireNonNull(httpClient);
        this.activityControls = Objects.requireNonNull(activityControls);
        this.mapper = Objects.requireNonNull(mapper);
        this.vertx = Objects.requireNonNull(vertx);
        this.cache = cache;
        this.keyExtractor = Objects.requireNonNull(keyExtractor);
        this.metrics = Objects.requireNonNull(metrics);
    }

    @Override
    public Future<InvocationResult<AuctionRequestPayload>> call(AuctionRequestPayload auctionRequestPayload,
                                                                AuctionInvocationContext invocationContext) {

        final long startNanos = System.nanoTime();
        final boolean trace = HookTrace.isEnabled(invocationContext);
        final IntentiqIdentityProperties properties = configResolver.resolve(invocationContext.accountConfig());
        final BidRequest bidRequest = auctionRequestPayload.bidRequest();
        final boolean stripRequestField = PartnerIdResolver.hasRequestField(bidRequest);
        final String requested = invocationContext.moduleContext() instanceof RequestPartnerContext early
                && !stripRequestField
                ? early.partnerId()
                : PartnerIdResolver.fromRequest(bidRequest);
        final PartnerIdResolver.Resolved partner = PartnerIdResolver.resolve(properties, requested);
        final String dpi = partner.partnerId();
        final String partnerNote = partner.requestRejected()
                ? "; the requested partner id is not in allowed-partner-ids, ignored"
                : "";
        if (partner.requestRejected()) {
            metrics.partnerNotAllowed();
        }
        if (StringUtils.isBlank(properties.getApiEndpoint())) {
            metrics.skipNoEndpoint(dpi);
            return skipped(startNanos, dpi, stripRequestField, trace, "no api-endpoint configured" + partnerNote);
        }
        if (StringUtils.isBlank(dpi)) {
            metrics.skipNoPartner(dpi);
            return skipped(startNanos, dpi, stripRequestField, trace, "no partner-id configured" + partnerNote);
        }
        if (PrivacySignals.isCoppa(bidRequest)) {
            metrics.skipCoppa(dpi);
            return skipped(startNanos, dpi, stripRequestField, trace, "regs.coppa=1");
        }
        if (PrivacySignals.isGdprWithoutConsent(bidRequest)) {
            metrics.skipNoConsent(dpi);
            return skipped(startNanos, dpi, stripRequestField, trace, "regs.gdpr=1 without a consent string");
        }
        if (!activityControls.isAllowed(invocationContext, bidRequest, Activity.MODIFY_UFDP)) {
            metrics.skipActivity(dpi);
            return skipped(startNanos, dpi, stripRequestField, trace, "enrichUfpd activity not allowed");
        }

        return resolveEids(properties, dpi, activityControls.maskForTransmission(invocationContext, bidRequest))
                .map(resolution -> {
                    final List<Eid> eids = resolution.eids();
                    final IntentiqIdentityModuleContext context = new IntentiqIdentityModuleContext(
                            startNanos, resolution.abTestUuid(), resolution.terminationCause(), dpi);
                    final List<String> messages = HookTrace.messages(trace,
                            resolvedMessage(resolution, dpi, startNanos) + partnerNote);
                    if (eids == null || eids.isEmpty()) {
                        metrics.eidsNone(dpi);
                        return result(context, null, stripRequestField, messages);
                    }
                    metrics.enriched(dpi);
                    return result(context, eids, stripRequestField, messages);
                })
                .otherwise(throwable -> {
                    conditionalLogger.warn("IntentIQ identity resolution failed, proceeding without enrichment: "
                            + throwable.getMessage(), LOG_SAMPLING_RATE);
                    metrics.apiError(dpi);
                    return result(new IntentiqIdentityModuleContext(startNanos, null, null, dpi), null,
                            stripRequestField,
                            HookTrace.messages(trace, "[enrich] failed: " + throwable.getMessage()
                                    + "; auction continues without IntentIQ ids; took " + millisSince(startNanos)
                                    + " ms"));
                });
    }

    private static Future<InvocationResult<AuctionRequestPayload>> skipped(long startNanos,
                                                                           String dpi,
                                                                           boolean stripRequestField,
                                                                           boolean trace,
                                                                           String reason) {

        return Future.succeededFuture(result(new IntentiqIdentityModuleContext(startNanos, null, null, dpi), null,
                stripRequestField,
                HookTrace.messages(trace, "[enrich] skipped: " + reason + "; no API call, user.eids unchanged")));
    }

    private static InvocationResult<AuctionRequestPayload> result(IntentiqIdentityModuleContext context,
                                                                  List<Eid> eids,
                                                                  boolean stripRequestField,
                                                                  List<String> debugMessages) {

        final boolean enrich = eids != null && !eids.isEmpty();
        if (!enrich && !stripRequestField) {
            return noAction(context, debugMessages);
        }

        return update(payload -> {
            final BidRequest request = stripRequestField
                    ? PartnerIdResolver.withoutRequestField(payload.bidRequest())
                    : payload.bidRequest();
            return AuctionRequestPayloadImpl.of(enrich ? enrichUserEids(request, eids) : request);
        }, context, debugMessages);
    }

    private static InvocationResult<AuctionRequestPayload> noAction(IntentiqIdentityModuleContext context,
                                                                    List<String> debugMessages) {

        return InvocationResultImpl.<AuctionRequestPayload>builder()
                .status(InvocationStatus.success)
                .action(InvocationAction.no_action)
                .moduleContext(context)
                .debugMessages(debugMessages)
                .build();
    }

    private static InvocationResult<AuctionRequestPayload> update(PayloadUpdate<AuctionRequestPayload> payloadUpdate,
                                                                  IntentiqIdentityModuleContext context,
                                                                  List<String> debugMessages) {

        return InvocationResultImpl.<AuctionRequestPayload>builder()
                .status(InvocationStatus.success)
                .action(InvocationAction.update)
                .payloadUpdate(payloadUpdate)
                .moduleContext(context)
                .debugMessages(debugMessages)
                .build();
    }

    private static BidRequest enrichUserEids(BidRequest bidRequest, List<Eid> resolvedEids) {
        final User user = bidRequest.getUser();
        final List<Eid> existingEids = user != null ? user.getEids() : null;
        final User enrichedUser = Optional.ofNullable(user)
                .map(User::toBuilder)
                .orElseGet(User::builder)
                .eids(mergeEids(ListUtils.emptyIfNull(existingEids), resolvedEids))
                .build();
        return bidRequest.toBuilder().user(enrichedUser).build();
    }

    private static List<Eid> mergeEids(List<Eid> existingEids, List<Eid> resolvedEids) {
        final Set<String> sources = existingEids.stream()
                .filter(Objects::nonNull)
                .map(Eid::getSource)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        final List<Eid> mergedEids = new ArrayList<>(existingEids);
        for (Eid eid : resolvedEids) {
            if (eid != null && (eid.getSource() == null || sources.add(eid.getSource()))) {
                mergedEids.add(eid);
            }
        }
        return mergedEids;
    }

    private Future<Resolution> resolveEids(IntentiqIdentityProperties properties,
                                           String dpi,
                                           BidRequest bidRequest) {

        final boolean cacheEnabled = cache != null && properties.getCache().isEnabled();
        final List<CacheKey> keys = cacheEnabled
                ? keyExtractor.candidateKeys(bidRequest, dpi)
                : Collections.emptyList();
        if (keys.isEmpty()) {
            return fetch(properties, dpi, bidRequest)
                    .map(response -> new Resolution(
                            extractEids(response), response.getAbTestUuid(), response.getTc(), "IntentIQ API"));
        }

        final String primaryType = keyTypeToken(keys.getFirst().type());
        final Promise<Resolution> owned = Promise.promise();
        final Future<Resolution> inFlight = claimOrJoin(keys, owned.future());
        if (inFlight != null) {
            metrics.inFlightJoined(dpi);
            return Future.fromCompletionStage(inFlight.toCompletionStage(), vertx.getOrCreateContext())
                    .map(resolution -> resolution.withSource(
                            "the same user's call in flight on this instance (" + resolution.source() + ")"))
                    .otherwise(new Resolution(
                            null, null, null, "the same user's call in flight on this instance, which failed"));
        }

        owned.future().onComplete(ignored -> keys.forEach(key -> inFlightByKey.remove(key.key(), owned.future())));
        lookupAndResolve(properties, bidRequest, keys, dpi, primaryType).onComplete(owned);
        return owned.future();
    }

    private Future<IiqResponse> fetch(IntentiqIdentityProperties properties, String dpi, BidRequest bidRequest) {
        final Long configuredTimeout = properties.getTimeout();
        final long timeout = configuredTimeout != null ? configuredTimeout : DEFAULT_TIMEOUT_MS;
        final long startNanos = System.nanoTime();
        return httpClient.get(resolveUrl(properties, dpi, bidRequest), resolveHeaders(bidRequest), timeout)
                .map(response -> {
                    final int status = response.getStatusCode();
                    if (status < 200 || status >= 300) {
                        throw new IllegalStateException("IntentIQ API answered HTTP " + status);
                    }
                    final IiqResponse parsed = mapper.decodeValue(response.getBody(), IiqResponse.class);
                    if (parsed == null) {
                        throw new IllegalStateException("IntentIQ API answered an empty body");
                    }
                    metrics.apiSuccess(dpi);
                    final Long terminationCause = parsed.getTc();
                    if (terminationCause != null) {
                        metrics.terminationCause(terminationCause, dpi);
                    }
                    return parsed;
                })
                .onComplete(ignored -> metrics.apiLatency(System.nanoTime() - startNanos, dpi));
    }

    private String resolveUrl(IntentiqIdentityProperties properties, String dpi, BidRequest bidRequest) {
        final String apiEndpoint = properties.getApiEndpoint();
        final StringBuilder url = new StringBuilder(apiEndpoint);
        url.append(apiEndpoint.contains("?") ? '&' : '?').append(IiqParam.AT.key()).append("=39");
        appendIfPresent(url, IiqParam.MI, "10");
        appendIfPresent(url, IiqParam.DPI, dpi);
        appendIfPresent(url, IiqParam.PT, "17");
        appendIfPresent(url, IiqParam.DPN, "1");
        appendIfPresent(url, IiqParam.SRVR_REQ, "true");
        appendIfPresent(url, IiqParam.SOURCE, SOURCE_PBJV);

        final Device device = bidRequest.getDevice();
        if (device != null) {
            appendIfPresent(url, IiqParam.IP, device.getIp());
            appendIfPresent(url, IiqParam.IPV6, device.getIpv6());
            appendIfPresent(url, IiqParam.UAS, device.getUa());
            appendIfPresent(url, IiqParam.UH, buildUaHints(device.getSua()));
            appendDeviceId(url, device);
        }
        appendIfPresent(url, IiqParam.REF, resolveRef(bidRequest));
        appendIfPresent(url, IiqParam.IIQUID, resolveIiqUid(bidRequest.getUser()));
        appendConsent(url, bidRequest);

        return url.toString();
    }

    private static void appendIfPresent(StringBuilder url, IiqParam param, String value) {
        if (StringUtils.isNotBlank(value)) {
            url.append('&').append(param.key()).append('=').append(encodeComponent(value));
        }
    }

    private static String encodeComponent(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String buildUaHints(UserAgent sua) {
        if (sua == null || !HIGH_ENTROPY_SUA_SOURCE.equals(sua.getSource())) {
            return null;
        }
        final Map<String, String> hints = new LinkedHashMap<>();
        appendBrowserHints(hints, sua.getBrowsers());
        if (sua.getMobile() != null) {
            hints.put("1", "?" + sua.getMobile());
        }
        appendPlatformHints(hints, sua.getPlatform());
        putQuoted(hints, "3", sua.getArchitecture());
        putQuoted(hints, "4", sua.getBitness());
        putQuoted(hints, "5", sua.getModel());
        return hints.isEmpty() ? null : mapper.encodeToString(hints);
    }

    private static void appendBrowserHints(Map<String, String> hints, List<BrandVersion> browsers) {
        if (browsers == null) {
            return;
        }
        final TreeMap<String, String> majorByBrand = new TreeMap<>();
        final TreeMap<String, String> fullByBrand = new TreeMap<>();
        for (BrandVersion browser : browsers) {
            if (browser == null || StringUtils.isBlank(browser.getBrand())
                    || CollectionUtils.isEmpty(browser.getVersion())) {
                continue;
            }
            final String fullVersion = String.join(".", browser.getVersion());
            final int dot = fullVersion.indexOf('.');
            majorByBrand.put(browser.getBrand(), dot > 0 ? fullVersion.substring(0, dot) : fullVersion);
            fullByBrand.put(browser.getBrand(), fullVersion);
        }
        putBrandList(hints, "0", majorByBrand);
        putBrandList(hints, "8", fullByBrand);
    }

    private static void putBrandList(Map<String, String> hints, String key, TreeMap<String, String> brandToVersion) {
        if (brandToVersion.isEmpty()) {
            return;
        }
        hints.put(key, brandToVersion.entrySet().stream()
                .map(entry -> quote(entry.getKey()) + ";v=" + quote(entry.getValue()))
                .collect(Collectors.joining(", ")));
    }

    private static String quote(String value) {
        return "\"" + value + "\"";
    }

    private static void appendPlatformHints(Map<String, String> hints, BrandVersion platform) {
        if (platform == null || StringUtils.isBlank(platform.getBrand())) {
            return;
        }
        hints.put("2", quote(platform.getBrand()));
        final List<String> version = platform.getVersion();
        if (CollectionUtils.isNotEmpty(version)) {
            hints.put("6", quote(String.join(".", version)));
        }
    }

    private static void putQuoted(Map<String, String> hints, String key, String value) {
        if (StringUtils.isNotBlank(value)) {
            hints.put(key, quote(value));
        }
    }

    private static void appendDeviceId(StringBuilder url, Device device) {
        final String ifa = device.getIfa();
        if (StringUtils.isBlank(ifa) || Integer.valueOf(1).equals(device.getLmt())
                || FirstPartyKeyExtractor.isZeroIfa(ifa)) {
            return;
        }

        final Integer deviceType = device.getDevicetype();
        final boolean ctv = deviceType != null && (deviceType == 3 || deviceType == 7);
        final String pcid = ctv ? ifa.toUpperCase(Locale.ROOT) : ifa;
        url.append('&').append(IiqParam.PCID.key()).append('=').append(encodeComponent(pcid))
                .append('&').append(IiqParam.IDTYPE.key()).append('=').append(ctv ? 8 : 4);
    }

    private static String resolveRef(BidRequest bidRequest) {
        final Site site = bidRequest.getSite();
        if (site != null) {
            return StringUtils.isNotBlank(site.getDomain()) ? site.getDomain() : site.getPage();
        }
        final App app = bidRequest.getApp();
        if (app != null) {
            return StringUtils.isNotBlank(app.getBundle()) ? app.getBundle() : app.getName();
        }
        return null;
    }

    private static String resolveIiqUid(User user) {
        final List<Eid> eids = user != null ? user.getEids() : null;
        return ListUtils.emptyIfNull(eids).stream()
                .filter(eid -> eid != null && IIQ_SOURCE.equals(eid.getSource()))
                .map(Eid::getUids)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .map(Uid::getId)
                .filter(StringUtils::isNotBlank)
                .findFirst()
                .orElse(null);
    }

    private static void appendConsent(StringBuilder url, BidRequest bidRequest) {
        final Regs regs = bidRequest.getRegs();
        if (regs != null) {
            appendIfPresent(url, IiqParam.GDPR, PrivacySignals.gdpr(bidRequest));
            appendIfPresent(url, IiqParam.US_PRIVACY, PrivacySignals.usPrivacy(bidRequest));
            appendIfPresent(url, IiqParam.GPP, PrivacySignals.gpp(bidRequest));
            appendIfPresent(url, IiqParam.GPP_SID, StringUtils.join(regs.getGppSid(), ','));
        }
    }

    private static MultiMap resolveHeaders(BidRequest bidRequest) {
        final MultiMap headers = HttpUtil.headers();
        HttpUtil.addHeaderIfValueIsNotEmpty(headers, GDPR_CONSENT_HEADER, PrivacySignals.consent(bidRequest));
        return headers;
    }

    private static List<Eid> extractEids(IiqResponse response) {
        final IiqData data = response != null ? response.getData() : null;
        return data != null ? data.getEids() : null;
    }

    private static String keyTypeToken(KeyType type) {
        return type != null ? type.name().toLowerCase(Locale.ROOT) : "unknown";
    }

    private Future<Resolution> claimOrJoin(List<CacheKey> keys, Future<Resolution> resolution) {
        for (int i = 0; i < keys.size(); i++) {
            final Future<Resolution> existing = inFlightByKey.putIfAbsent(keys.get(i).key(), resolution);
            if (existing != null) {
                for (int j = 0; j < i; j++) {
                    inFlightByKey.remove(keys.get(j).key(), resolution);
                }
                return existing;
            }
        }
        return null;
    }

    private Future<Resolution> lookupAndResolve(IntentiqIdentityProperties properties,
                                                BidRequest bidRequest,
                                                List<CacheKey> keys,
                                                String dpi,
                                                String primaryType) {

        return cache.get(keys).compose(result -> switch (result.state()) {
            case HIT -> {
                metrics.cacheHit(layerToken(result.layer()), keyTypeToken(result.keyType()), dpi);
                yield Future.succeededFuture(new Resolution(result.eids(), result.abTestUuid(),
                        result.terminationCause(), "cache " + layerToken(result.layer()) + " hit ("
                        + keyTypeToken(result.keyType()) + " key)"));
            }
            case NEGATIVE -> {
                final String type = keyTypeToken(result.keyType());
                metrics.cacheMiss(type, dpi);
                metrics.cacheNegativeHit(layerToken(result.layer()), type, dpi);
                yield Future.succeededFuture(new Resolution(null, result.abTestUuid(), result.terminationCause(),
                        "cache " + layerToken(result.layer()) + " negative entry (" + type
                                + " key), no API call"));
            }
            case IN_PROGRESS -> {
                metrics.cacheInProgress(layerToken(result.layer()), keyTypeToken(result.keyType()), dpi);
                yield Future.succeededFuture(new Resolution(null, null, null,
                        "cache " + layerToken(result.layer()) + " in-progress marker ("
                                + keyTypeToken(result.keyType()) + " key): another PBS instance is calling the API"));
            }
            case MISS -> {
                metrics.cacheMiss(primaryType, dpi);
                cache.putInProgress(keys);
                yield fetchAndCache(properties, dpi, bidRequest, keys);
            }
        });
    }

    private static String layerToken(CacheResult.Layer layer) {
        return layer != null ? layer.name().toLowerCase(Locale.ROOT) : "unknown";
    }

    private Future<Resolution> fetchAndCache(IntentiqIdentityProperties properties,
                                             String dpi,
                                             BidRequest bidRequest,
                                             List<CacheKey> keys) {

        return fetch(properties, dpi, bidRequest)
                .map(response -> {
                    final List<Eid> eids = extractEids(response);
                    final long cttl = ObjectUtils.firstNonNull(response.getCttl(), 0L);
                    if (eids != null && !eids.isEmpty()) {
                        cache.put(keys, eids, response.getAbTestUuid(), response.getTc(), cttl);
                    } else {
                        cache.putNegative(keys, response.getAbTestUuid(), response.getTc(), cttl);
                    }
                    return new Resolution(eids, response.getAbTestUuid(), response.getTc(),
                            "IntentIQ API (cache miss)");
                })
                .onFailure(ignored -> cache.clearInProgress(keys));
    }

    private static String resolvedMessage(Resolution resolution, String dpi, long startNanos) {
        final List<Eid> eids = resolution.eids();
        final String result = eids == null || eids.isEmpty()
                ? "no ids"
                : eids.size() + " eid(s): " + eids.stream().map(Eid::getSource).collect(Collectors.joining(", "));
        return "[enrich] partner " + dpi + ": " + result + "; source: " + resolution.source()
                + "; tc=" + resolution.terminationCause() + ", abTestUuid=" + resolution.abTestUuid()
                + "; took " + millisSince(startNanos) + " ms";
    }

    private static long millisSince(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    @Override
    public String code() {
        return CODE;
    }

    private record Resolution(List<Eid> eids, String abTestUuid, Long terminationCause, String source) {

        Resolution withSource(String newSource) {
            return new Resolution(eids, abTestUuid, terminationCause, newSource);
        }
    }

    @Value(staticConstructor = "of")
    static class IiqResponse {

        @JsonDeserialize(using = LenientIiqDataDeserializer.class)
        IiqData data;

        Long cttl;

        @JsonProperty("abTestUuid")
        String abTestUuid;

        Long tc;
    }

    @Value(staticConstructor = "of")
    static class IiqData {

        List<Eid> eids;
    }

    // IntentIQ answers "data": "" instead of an object when it has no match.
    static class LenientIiqDataDeserializer extends JsonDeserializer<IiqData> {

        @Override
        public IiqData deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            final JsonNode node = parser.readValueAsTree();
            if (node == null || !node.isObject()) {
                return null;
            }
            return parser.getCodec().treeToValue(node, IiqData.class);
        }
    }
}
