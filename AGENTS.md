# AGENTS.md

Guidance for contributors to Prebid Server Java, and for the coding agents they
work with. This file lists what maintainers check in adapter and module
reviews: a new adapter, a new alias, a change to an existing adapter, a port of
a Prebid Server Go adapter, or a module, with a section for core PRs. Meet each
item before you open the PR. Update this file in the same PR when a review
expectation changes.

It covers the adapter review rules shared with Prebid Server Go, written for
the Java code base; the requirements of the published guides; and recurring
points from human reviewers' feedback on this repository. Each item has a
stable id in backticks and says which PRs it applies to. Items that share an id
with the Prebid Server Go `AGENTS.md` ask for the same thing in both servers.

Read the published guide,
[Adding a New Bidder (Java)](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html),
and this repository's [code style](docs/developers/code-style.md),
[porting guide](docs/developers/bid-adapter-porting-guide.md) and
[code review](docs/developers/code-reviews.md) pages first. This file does not
repeat them; where it states one of their requirements, it links the page.

## Contents

- [Which items apply](#which-items-apply)
- [Pre-PR checklist](#pre-pr-checklist)
- [Questions to answer in the PR description](#questions-to-answer-in-the-pr-description)
- [Worked examples](#worked-examples)
- [The pull request](#the-pull-request)
- [Bidder code and registration](#bidder-code-and-registration)
- [Bidder config (`src/main/resources/bidder-config/<bidder>.yaml`)](#bidder-config-srcmainresourcesbidder-configbidderyaml)
- [Aliases and the generic adapter](#aliases-and-the-generic-adapter)
- [Endpoint](#endpoint)
- [Bidder params](#bidder-params)
- [Building requests (`makeHttpRequests`)](#building-requests-makehttprequests)
- [Handling responses (`makeBids`)](#handling-responses-makebids)
- [Java code](#java-code)
- [Tests](#tests)
- [User sync](#user-sync)
- [Documentation (prebid.github.io)](#documentation-prebidgithubio)
- [Go/Java parity](#gojava-parity)
- [Core PRs](#core-prs)
- [Prebid Server modules](#prebid-server-modules)

## Which items apply

- **New adapters**: the PR adds a bidder (a `bidder-config` YAML file, a
  `Bidder` class and a `Configuration` class).
- **Aliases**: the PR adds an alias under an existing bidder's `aliases:`
  block.
- **Ports**: the PR brings a Prebid Server Go adapter, alias or change to Java.
  Every item for new adapters, aliases or changes applies, plus
  [Go/Java parity](#gojava-parity).
- **Changes to ...**: the PR changes that part of an existing bidder: its
  endpoint, request or response code, params, user sync, maintainer, GVL id
  (`vendor-id`), media types, alias parent, YAML settings, or tests.
- **Every adapter PR**: the item applies whatever the PR changes.
- **Core PRs** and **Module PRs**: their own sections near the end.

## Pre-PR checklist

**Files.** A new adapter adds or changes these, and nothing else:

- `src/main/resources/bidder-config/{bidder}.yaml`
- `src/main/resources/static/bidder-params/{bidder}.json`
- `src/main/java/org/prebid/server/proto/openrtb/ext/request/{bidder}/ExtImp{Bidder}.java`
- `src/main/java/org/prebid/server/bidder/{bidder}/{Bidder}Bidder.java`
- `src/main/java/org/prebid/server/spring/config/bidder/{Bidder}Configuration.java`
- `src/test/java/org/prebid/server/bidder/{bidder}/{Bidder}BidderTest.java`
- `src/test/java/org/prebid/server/it/{Bidder}Test.java`, with its four JSON
  files under `src/test/resources/org/prebid/server/it/openrtb2/{bidder}/`
- its two lines in `src/test/resources/org/prebid/server/it/test-application.properties`

An alias adds only its entry under the parent's `aliases:` block (and, for an
alias that forwards OpenRTB unchanged, an integration test), plus its own docs
page.

**Checks.** Run what CI runs, and the tests reviewers read:

```sh
mvn -B package --file extra/pom.xml        # what CI runs: checkstyle (validate phase), build and unit tests
mvn checkstyle:check                       # checkstyle alone
mvn test -Dtest={Bidder}BidderTest         # the bidder's unit tests
mvn test -Dtest={Bidder}Test               # the bidder's integration test (starts the server)
mvn test -Dtest={Bidder}BidderTest -Dcheckstyle.skip   # while debugging only
```

CI also runs the functional tests (Groovy, in Docker); see
[functional tests](docs/developers/functional-tests.md) to run them locally.

**PR description.** Fill in the repository's PR template, including the new
bid adapter checklist. Title a port "Port {Bidder}: New Adapter", "Port
{Bidder}: {change}" or "Port {Alias}: New alias for {Bidder}", and link the
Prebid Server Go PR. Include:

- for each endpoint you declare, `curl -i --location --request POST <endpoint>`
  and the status line it got (an error status such as 400 is an answer; an
  unresolved host or a 404 is not);
- a link to the docs PR in prebid/prebid.github.io, or to the existing page;
- the answers to the questions in the next section that apply to your bidder;
- for a port, any difference from the Go adapter and why.

## Questions to answer in the PR description

Where one of these applies to your bidder, answering it in the PR description
saves a review round.

- `mock-bids-like-live`: What mtype and cur do your bidder's live bids carry, so the exemplary mock responses can be compared with them?
- `endpoint-subdomain-closed-set`: Which values can the varying subdomain of your bidder's endpoint take?
- `gzip-support-known`: Does your bidder's endpoint accept gzip-compressed request bodies (Content-Encoding: gzip)?
- `maintainer-shared-mailbox`: Is your bidder's maintainer email a shared team mailbox rather than one person's address?
- `gvl-id-own-company`: Does the GVL id your bidder declares belong to its own company or its umbrella company?
- `usersync-iframe-page-cost`: What does your bidder's iframe sync page load or run besides the setuid call?
- `openrtb-version-declared`: Does your bidder's endpoint expect OpenRTB 2.6 requests?
- `vast-tracking-allowed`: Is it intended that your bidder writes modifying-vast-xml-allowed: false, which opts its video bids out of Prebid Server's video impression tracking?
- `openrtb-fields-where-endpoint-reads`: Does your bidder's endpoint read the privacy fields (GDPR, consent, US privacy), schain and eids where the declared OpenRTB version puts them?
- `white-label-is-alias`: Is your bidder a white label of another adapter, and if so, can it be added as an alias of that adapter?
- `new-packages-maintained`: Why is the new dependency needed, and is it maintained and widely used?
- `same-code-as-prebidjs`: Does your bidder also have a Prebid.js adapter, and under which bidder code?

## Worked examples

These examples follow the items below for a made-up bidder. The code compiles
with this repository, passes checkstyle, and its unit and integration tests
pass. Replace `example` and `Example` with your bidder code throughout.

### Bidder config

`src/main/resources/bidder-config/example.yaml`: a fixed host with the
publisher id in the path, a shared maintainer mailbox, the company's own GVL id
(`vendor-id`), the OpenRTB version the endpoint reads, only the media types the
code handles, and both sync types with every privacy macro in Java's syntax
(`{gdpr}`, `{gdpr_consent}`, `{us_privacy}`, `{gpp}`, `{gpp_sid}`,
`{redirect_url}`).

```yaml
adapters:
  example:
    endpoint: https://bid.example.com/openrtb/{PublisherId}
    endpoint-compression: gzip
    ortb-version: "2.6"
    modifying-vast-xml-allowed: true
    meta-info:
      maintainer-email: prebid@example.com
      app-media-types:
        - banner
        - video
      site-media-types:
        - banner
        - video
      supported-vendors:
      vendor-id: 42
    usersync:
      cookie-family-name: example
      iframe:
        url: https://sync.example.com/iframe?gdpr={gdpr}&gdpr_consent={gdpr_consent}&us_privacy={us_privacy}&gpp={gpp}&gpp_sid={gpp_sid}&redirect={redirect_url}
        uid-macro: '$UID'
      redirect:
        url: https://sync.example.com/redirect?gdpr={gdpr}&gdpr_consent={gdpr_consent}&us_privacy={us_privacy}&gpp={gpp}&gpp_sid={gpp_sid}&redirect={redirect_url}
        uid-macro: '$UID'
```

`endpoint-compression` sits beside `endpoint`, not under `meta-info`; leave it
out if the endpoint does not accept gzip. Set `vendor-id: 0` if you are not on
the IAB Global Vendor List, and leave out `ortb-version` if the endpoint reads
OpenRTB 2.5 locations.

### Params schema and ext class

`src/main/resources/static/bidder-params/example.json`:

```json
{
  "$schema": "http://json-schema.org/draft-04/schema#",
  "title": "Example Adapter Params",
  "description": "A schema which validates params accepted by the Example adapter",
  "type": "object",
  "properties": {
    "publisherId": {
      "type": "string",
      "description": "Publisher ID",
      "minLength": 1,
      "pattern": "^[0-9A-Za-z-]+$"
    },
    "placementId": {
      "type": "string",
      "description": "Placement ID",
      "minLength": 1
    }
  },
  "required": ["publisherId", "placementId"]
}
```

`ExtImpExample` names the same properties. The project's mapper uses snake case
by default, so a camelCase JSON name needs `@JsonProperty`; a snake_case one
does not.

```java
@Value(staticConstructor = "of")
public class ExtImpExample {

    @JsonProperty("publisherId")
    String publisherId;

    @JsonProperty("placementId")
    String placementId;
}
```

### Configuration class

`src/main/java/org/prebid/server/spring/config/bidder/ExampleConfiguration.java`
registers the bidder with Spring:

```java
@Configuration
@PropertySource(value = "classpath:/bidder-config/example.yaml", factory = YamlPropertySourceFactory.class)
public class ExampleConfiguration {

    private static final String BIDDER_NAME = "example";

    @Bean("exampleConfigurationProperties")
    @ConfigurationProperties("adapters.example")
    BidderConfigurationProperties configurationProperties() {
        return new BidderConfigurationProperties();
    }

    @Bean
    BidderDeps exampleBidderDeps(BidderConfigurationProperties exampleConfigurationProperties,
                                         CurrencyConversionService currencyConversionService,
                                         JacksonMapper mapper) {

        return BidderDepsAssembler.forBidder(BIDDER_NAME)
                .withConfig(exampleConfigurationProperties)
                .bidderCreator(config -> new ExampleBidder(config.getEndpoint(), currencyConversionService, mapper))
                .assemble();
    }
}
```

### Bidder code

`src/main/java/org/prebid/server/bidder/example/ExampleBidder.java`. The
endpoint is parsed once, as a `Uri` template, in the constructor; `Uri.of`
also validates it.

```java
public class ExampleBidder implements Bidder<BidRequest> {

    private static final TypeReference<ExtPrebid<?, ExtImpExample>> EXAMPLE_EXT_TYPE_REFERENCE =
            new TypeReference<>() {
            };
    private static final String BIDDER_CURRENCY = "USD";
    private static final String PUBLISHER_ID_MACRO = "PublisherId";
    private static final String OPENRTB_VERSION = "2.6";

    private final Uri endpointUrl;
    private final CurrencyConversionService currencyConversionService;
    private final JacksonMapper mapper;

    public ExampleBidder(String endpointUrl,
                         CurrencyConversionService currencyConversionService,
                         JacksonMapper mapper) {

        this.endpointUrl = Uri.of(Objects.requireNonNull(endpointUrl));
        this.currencyConversionService = Objects.requireNonNull(currencyConversionService);
        this.mapper = Objects.requireNonNull(mapper);
    }
```

`makeHttpRequests` parses each imp's bidder params, converts floors, groups
imps by the param that goes into the URL (so imps for different publishers are
never sent with one publisher's id), and collects every error instead of
failing fast. Helper methods throw `PreBidException`, and the loop turns it
into a `BidderError`:

```java
@Override
public Result<List<HttpRequest<BidRequest>>> makeHttpRequests(BidRequest bidRequest) {
    final List<BidderError> errors = new ArrayList<>();
    final Map<String, List<Imp>> publisherIdToImps = new LinkedHashMap<>();

    for (Imp imp : bidRequest.getImp()) {
        try {
            final ExtImpExample extImp = parseImpExt(imp);
            publisherIdToImps.computeIfAbsent(extImp.getPublisherId(), key -> new ArrayList<>())
                    .add(modifyImp(imp, bidRequest));
        } catch (PreBidException e) {
            errors.add(BidderError.badInput(e.getMessage()));
        }
    }

    final List<HttpRequest<BidRequest>> httpRequests = publisherIdToImps.entrySet().stream()
            .map(entry -> makeHttpRequest(bidRequest, entry.getKey(), entry.getValue()))
            .toList();

    return Result.of(httpRequests, errors);
}

private ExtImpExample parseImpExt(Imp imp) {
    try {
        return mapper.mapper().convertValue(imp.getExt(), EXAMPLE_EXT_TYPE_REFERENCE).getBidder();
    } catch (IllegalArgumentException e) {
        throw new PreBidException("imp %s: invalid imp.ext: %s".formatted(imp.getId(), e.getMessage()));
    }
}
```

Convert floors for an endpoint that takes them in one currency, and keep
`bidfloorcur` in step:

```java
private Imp modifyImp(Imp imp, BidRequest bidRequest) {
    final Price bidFloor = Price.of(imp.getBidfloorcur(), imp.getBidfloor());
    if (!BidderUtil.shouldConvertBidFloor(bidFloor, BIDDER_CURRENCY)) {
        return imp;
    }

    final BigDecimal convertedFloor = currencyConversionService.convertCurrency(
            bidFloor.getValue(), bidRequest, bidFloor.getCurrency(), BIDDER_CURRENCY);

    return imp.toBuilder()
            .bidfloor(convertedFloor)
            .bidfloorcur(BIDDER_CURRENCY)
            .build();
}
```

Build each request with the `Uri` template (it escapes the macro value),
`HttpUtil.headers()` (`Content-Type` and `Accept`), the OpenRTB version header
when the YAML declares that version, and the device's User-Agent and IP:

```java
private HttpRequest<BidRequest> makeHttpRequest(BidRequest bidRequest, String publisherId, List<Imp> imps) {
    final BidRequest outgoingRequest = bidRequest.toBuilder().imp(imps).build();

    return HttpRequest.<BidRequest>builder()
            .method(HttpMethod.POST)
            .uri(endpointUrl.replaceMacro(PUBLISHER_ID_MACRO, publisherId).expand())
            .headers(makeHeaders(bidRequest.getDevice()))
            .body(mapper.encodeToBytes(outgoingRequest))
            .impIds(BidderUtil.impIds(outgoingRequest))
            .payload(outgoingRequest)
            .build();
}

private static MultiMap makeHeaders(Device device) {
    final MultiMap headers = HttpUtil.headers()
            .add(HttpUtil.X_OPENRTB_VERSION_HEADER, OPENRTB_VERSION);

    if (device != null) {
        HttpUtil.addHeaderIfValueIsNotEmpty(headers, HttpUtil.USER_AGENT_HEADER, device.getUa());
        HttpUtil.addHeaderIfValueIsNotEmpty(headers, HttpUtil.X_FORWARDED_FOR_HEADER, device.getIp());
        HttpUtil.addHeaderIfValueIsNotEmpty(headers, HttpUtil.X_FORWARDED_FOR_HEADER, device.getIpv6());
    }
    return headers;
}
```

`makeBids` does not look at the HTTP status (the core handles 204 and errors
before calling it), decodes with the injected mapper, filters nulls in the
stream, takes each bid's type from `mtype`, and reports a bad bid as a
`badServerResponse` error without dropping the others:

```java
@Override
public Result<List<BidderBid>> makeBids(BidderCall<BidRequest> httpCall, BidRequest bidRequest) {
    final BidResponse bidResponse;
    try {
        bidResponse = mapper.decodeValue(httpCall.getResponse().getBody(), BidResponse.class);
    } catch (DecodeException e) {
        return Result.withError(BidderError.badServerResponse(e.getMessage()));
    }

    final List<BidderError> errors = new ArrayList<>();
    final List<BidderBid> bids = extractBids(bidResponse, errors);
    return Result.of(bids, errors);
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
            .map(bid -> makeBidderBid(bid, bidResponse.getCur(), errors))
            .filter(Objects::nonNull)
            .toList();
}

private static BidderBid makeBidderBid(Bid bid, String currency, List<BidderError> errors) {
    final BidType bidType = getBidType(bid);
    if (bidType == null) {
        errors.add(BidderError.badServerResponse(
                "bid %s for imp %s: unsupported mtype %s".formatted(bid.getId(), bid.getImpid(), bid.getMtype())));
        return null;
    }
    return BidderBid.of(bid, bidType, currency);
}

private static BidType getBidType(Bid bid) {
    return switch (bid.getMtype()) {
        case 1 -> BidType.banner;
        case 2 -> BidType.video;
        case 3 -> BidType.audio;
        case 4 -> BidType.xNative;
        case null, default -> null;
    };
}
```

### Unit test

`src/test/java/org/prebid/server/bidder/example/ExampleBidderTest.java`: given,
when, then; one behaviour per test; tests grouped by the method they cover;
assertions with `extracting` and on whole `BidderBid` objects; a made-up
endpoint.

```java
@ExtendWith(MockitoExtension.class)
public class ExampleBidderTest extends VertxTest {

    private static final String ENDPOINT_URL = "https://test.endpoint.example/openrtb/{PublisherId}";

    @Mock
    private CurrencyConversionService currencyConversionService;

    private ExampleBidder target;

    @BeforeEach
    public void setUp() {
        target = new ExampleBidder(ENDPOINT_URL, currencyConversionService, jacksonMapper);
    }

    @Test
    public void creationShouldFailOnInvalidEndpointUrl() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ExampleBidder("invalid_url", currencyConversionService, jacksonMapper));
    }

    @Test
    public void makeHttpRequestsShouldMakeOneRequestPerPublisherId() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .imp(asList(
                        givenImp(imp -> imp.id("imp1"), "pub1"),
                        givenImp(imp -> imp.id("imp2"), "pub2")))
                .build();

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(HttpRequest::getUri)
                .containsExactly(
                        "https://test.endpoint.example/openrtb/pub1",
                        "https://test.endpoint.example/openrtb/pub2");
    }

    @Test
    public void makeHttpRequestsShouldReturnBadInputErrorWhenImpExtIsInvalid() {
        // given
        final BidRequest bidRequest = BidRequest.builder()
                .imp(List.of(Imp.builder()
                        .id("imp1")
                        .ext(mapper.createObjectNode().put("bidder", "not-an-object"))
                        .build()))
                .build();

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getValue()).isEmpty();
        assertThat(result.getErrors()).hasSize(1)
                .allSatisfy(error -> {
                    assertThat(error.getType()).isEqualTo(BidderError.Type.bad_input);
                    assertThat(error.getMessage()).startsWith("imp imp1: invalid imp.ext:");
                });
    }

    @Test
    public void makeHttpRequestsShouldConvertBidFloorToUsd() {
        // given
        given(currencyConversionService.convertCurrency(any(), any(), eq("EUR"), eq("USD")))
                .willReturn(BigDecimal.TEN);
        final BidRequest bidRequest = BidRequest.builder()
                .imp(List.of(givenImp(imp -> imp.bidfloor(BigDecimal.ONE).bidfloorcur("EUR"), "pub1")))
                .build();

        // when
        final Result<List<HttpRequest<BidRequest>>> result = target.makeHttpRequests(bidRequest);

        // then
        assertThat(result.getErrors()).isEmpty();
        assertThat(result.getValue())
                .extracting(HttpRequest::getPayload)
                .flatExtracting(BidRequest::getImp)
                .extracting(Imp::getBidfloor, Imp::getBidfloorcur)
                .containsExactly(tuple(BigDecimal.TEN, "USD"));
    }

    @Test
    public void makeBidsShouldReturnValidBidsAndErrorForUnsupportedMtype() throws JsonProcessingException {
        // given
        final BidderCall<BidRequest> httpCall = givenHttpCall(BidResponse.builder()
                .cur("EUR")
                .seatbid(List.of(SeatBid.builder()
                        .bid(asList(
                                Bid.builder().id("bid1").impid("imp1").mtype(1).build(),
                                Bid.builder().id("bid2").impid("imp2").mtype(7).build()))
                        .build()))
                .build());

        // when
        final Result<List<BidderBid>> result = target.makeBids(httpCall, null);

        // then
        assertThat(result.getValue())
                .containsExactly(BidderBid.of(Bid.builder().id("bid1").impid("imp1").mtype(1).build(), banner, "EUR"));
        assertThat(result.getErrors())
                .containsExactly(BidderError.badServerResponse("bid bid2 for imp imp2: unsupported mtype 7"));
    }

    private static Imp givenImp(UnaryOperator<Imp.ImpBuilder> impCustomizer, String publisherId) {
        return impCustomizer.apply(Imp.builder()
                        .id("imp1")
                        .ext(mapper.valueToTree(ExtPrebid.of(null, ExtImpExample.of(publisherId, "placement1")))))
                .build();
    }

    private static BidderCall<BidRequest> givenHttpCall(BidResponse bidResponse) throws JsonProcessingException {
        return BidderCall.succeededHttp(
                HttpRequest.<BidRequest>builder().build(),
                HttpResponse.of(200, null, mapper.writeValueAsString(bidResponse)),
                null);
    }
}
```

### Integration test

`src/test/java/org/prebid/server/it/ExampleTest.java` starts the server with
the bidder configured, checks the request it sends, and the auction response:

```java
public class ExampleTest extends IntegrationTest {

    @Test
    public void openrtb2AuctionShouldRespondWithBidsFromExample() throws IOException, JSONException {
        // given
        WIRE_MOCK_RULE.stubFor(post(urlPathEqualTo("/example-exchange/pub1"))
                .withRequestBody(equalToJson(
                        jsonFrom("openrtb2/example/test-example-bid-request.json")))
                .willReturn(aResponse().withBody(
                        jsonFrom("openrtb2/example/test-example-bid-response.json"))));

        // when
        final Response response = responseFor("openrtb2/example/test-auction-example-request.json",
                Endpoint.openrtb2_auction);

        // then
        assertJsonEquals("openrtb2/example/test-auction-example-response.json", response,
                singletonList("example"));
    }
}
```

`test-application.properties` points the bidder at the test's mock server:

```properties
adapters.example.enabled=true
adapters.example.endpoint=http://localhost:8090/example-exchange/{PublisherId}
```

The four files under `src/test/resources/org/prebid/server/it/openrtb2/example/`
are the auction request (one imp, one media type, the bidder's params under
`imp.ext.example`), the request the bidder sends, the mock response, and the
auction response:

```json
{
  "id": "request_id",
  "imp": [
    {
      "id": "imp_id",
      "banner": {
        "w": 300,
        "h": 250
      },
      "ext": {
        "example": {
          "publisherId": "pub1",
          "placementId": "placement1"
        }
      }
    }
  ],
  "tmax": 5000,
  "regs": {
    "ext": {
      "gdpr": 0
    }
  }
}
```

```json
{
  "id": "request_id",
  "imp": [
    {
      "id": "imp_id",
      "secure": 1,
      "banner": {
        "w": 300,
        "h": 250
      },
      "ext": {
        "tid": "${json-unit.any-string}",
        "bidder": {
          "publisherId": "pub1",
          "placementId": "placement1"
        }
      }
    }
  ],
  "source": {
    "tid": "${json-unit.any-string}"
  },
  "site": {
    "domain": "www.example.com",
    "page": "http://www.example.com",
    "publisher": {
      "domain": "example.com"
    },
    "ext": {
      "amp": 0
    }
  },
  "device": {
    "ua": "userAgent",
    "ip": "193.168.244.1"
  },
  "at": 1,
  "tmax": "${json-unit.any-number}",
  "cur": [
    "USD"
  ],
  "regs": {
    "gdpr": 0
  },
  "ext": {
    "prebid": {
      "server": {
        "externalurl": "http://localhost:8080",
        "gvlid": 1,
        "datacenter": "local",
        "http_method": "POST",
        "endpoint": "/openrtb2/auction"
      }
    }
  }
}
```

Keep the integration test to this happy path; test headers, macros and every
other case in the unit tests.

## The pull request

- `one-bidder-per-pr` (new adapters, aliases, ports): Add at most one new
  adapter or alias per PR.
- `no-unrelated-files` (every adapter PR): Change only files that belong to
  your adapter or alias: those in the [pre-PR checklist](#pre-pr-checklist).
  Revert whitespace-only and unrelated changes, and do not touch
  `generic.yaml` or other bidders' files.
- `adapter-core-separate` (changes to core files): Keep core changes out of a
  PR that changes a bidder. Open a core change as its own PR.
- `dependencies-unchanged` (changes to `pom.xml`): Do not change `pom.xml` in
  an adapter PR.
- `no-duplicate-library` (new adapters, changes to request code or `pom.xml`):
  Do not add a dependency that duplicates a library the project already uses
  for the same purpose. Use the project's own utilities (`BidderUtil`,
  `HttpUtil`, Apache Commons `CollectionUtils`, `StringUtils`, `ObjectUtils`,
  `ListUtils`) before writing your own.
- `new-packages-maintained` (new adapters, changes to `pom.xml`): Make any new
  dependency a maintained and widely adopted package, add it directly (not
  through a transitive dependency) with its version in a `pom.xml` property,
  and say in the PR why it is needed.
  Docs: [code style](docs/developers/code-style.md#transitive-dependencies).
- `no-competing-pr` (new adapters, aliases): Check that no other open PR adds
  the same bidder. If one does, say in your PR how the two relate.
- `no-duplicate-pr` (every adapter PR): Check that no other open PR makes the
  same change to the same bidder files. If one does, say which of the two
  should go ahead.
- `server-builds-and-starts` (every adapter PR): Make sure the server builds
  and starts with your change: the integration test starts it with your
  bidder's configuration.
- `ci-passes` (every adapter PR): Make the PR's CI checks pass, checkstyle
  included.
- `author-responsive` (every adapter PR): Respond when reviewers contact you on
  the PR or by email. A PR whose author cannot be reached after several
  attempts is closed.

What reviewers also ask for:

- `java-pr-template` (every adapter PR): Fill in the PR template, including
  the new bid adapter checklist and the test plan. Docs:
  [PR template](.github/pull_request_template.md).
- `java-port-title` (ports): Title a port "Port {Bidder}: New Adapter", "Port
  {Bidder}: {change}" or "Port {Alias}: New alias for {Bidder}", link the
  Prebid Server Go PR and any issue it resolves. Docs:
  [porting guide](docs/developers/bid-adapter-porting-guide.md#pull-request-requirements).
- `java-coverage` (every adapter PR): Cover at least 90% of the changed code
  with tests. Docs: [contributing](docs/developers/contributing.md#add-tests).
- `java-keep-branch-current` (every adapter PR): Merge the latest `master`
  when reviewers ask: configuration classes and YAML conventions change
  between releases, and reviewers check against current `master`.
- `java-no-leftovers` (every adapter PR): Remove comments that restate the
  code, commented-out code, `System.out` calls, TODOs and stray files.

## Bidder code and registration

- `bidder-code-six-char-unique` (new adapters, aliases): Choose a bidder code
  whose first six characters differ from those of every other bidder code,
  aliases included.
- `same-code-as-prebidjs` (new adapters): If your bidder also has a Prebid.js
  adapter, use the same bidder code in both, and in Prebid Server Go.
- `adapter-registered` (new adapters): Register a new adapter with a
  `Configuration` class in `org.prebid.server.spring.config.bidder` that loads
  its YAML file and builds the bidder with `BidderDepsAssembler` (see the
  [worked example](#configuration-class)).

## Bidder config (`src/main/resources/bidder-config/<bidder>.yaml`)

- `bidder-info-known-keys` (new adapters, aliases, changes to YAML settings):
  Use only keys the server reads (`BidderConfigurationProperties`, `MetaInfo`,
  the usersync properties), each at its own level: `endpoint-compression` and
  `ortb-version` beside `endpoint`, not under `meta-info`, and `usersync`
  beside `meta-info`, not inside it. A key nothing reads is asked about or
  removed.
- `maintainer-shared-mailbox` (new adapters, aliases, changes to the
  maintainer): Set `meta-info.maintainer-email` to a shared team mailbox (a
  group distribution list) that someone monitors, not one person's address.
  Docs: [code reviews](docs/developers/code-reviews.md#review-priorities),
  [module rules](https://docs.prebid.org/dev-docs/module-rules.html#global-module-rules).
- `maintainer-email-verified` (new adapters, aliases, changes to the
  maintainer): Make sure the maintainer mailbox receives mail from outside your
  company and that someone answers it: the maintainers write to it to confirm
  it works, and expect a reply.
- `gvl-id-listed` (new adapters, aliases, changes to the GVL id): If you set
  `meta-info.vendor-id`, make it an id that names a vendor in the current IAB
  Global Vendor List; use `0` if you are not on it.
- `gvl-id-own-company` (new adapters, aliases, changes to the GVL id): Use your
  own company's GVL id (or your umbrella company's), never that of a partner or
  another company you work with.
- `openrtb-version-declared` (new adapters, changes to YAML settings or request
  code): If your endpoint takes OpenRTB 2.6 requests, set `ortb-version: "2.6"`.
  Without it, the server moves GDPR, consent, US privacy, schain, eids and the
  rewarded flag to their 2.5 `ext` locations before calling your bidder. The
  integration test's expected request shows which locations your bidder gets.
- `vast-tracking-allowed` (new adapters, aliases, changes to YAML settings): If
  you declare video, do not set `modifying-vast-xml-allowed: false` unless you
  mean to opt your video bids out of the server's video impression tracking,
  which host companies depend on. If you do mean it, say why in the PR.

What the published docs also require:

- `java-yaml-media-types` (new adapters, changes to media types): List in
  `app-media-types`, `site-media-types` and `dooh-media-types` exactly the
  media types the code handles, and leave out a list you do not support rather
  than declaring it empty. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-config-yaml).
- `java-supported-vendors` (new adapters): Use only `supported-vendors`
  constants from `ViewabilityVendors`, or leave the key empty. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-config-yaml).
- `java-default-endpoint` (new adapters): Give the YAML an `endpoint` that
  works for any host. If hosts must configure the real one, set a placeholder
  such as `https://localhost` so the server still starts, and keep test or
  alternate URLs in the YAML (as extra properties of the bidder's
  configuration properties class), never hard-coded in Java. Docs:
  [porting guide](docs/developers/bid-adapter-porting-guide.md#specific-rules-and-tips-for-porting).
- `geoscope` (new adapters, aliases, changes to YAML settings): Declare where
  you do business in `geoscope`, so hosts can disable you where you do not bid:
  a YAML list of 3-letter country codes, `EEA` or `global`, each of which can be
  negated (`!EEA`). Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-config-yaml).
- `multiformat` (new adapters, changes to media types): Handle imps with more
  than one media type: set `ortb.multiformat-supported: false` if your endpoint
  cannot take them, or have the bidder choose one format or make one call per
  format. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#multiformat).

## Aliases and the generic adapter

- `white-label-is-alias` (new adapters): If your adapter is essentially a copy
  of another adapter, add it as an alias of that adapter (an entry under its
  `aliases:` block) instead of copying the code.
- `alias-no-repeated-parent-values` (aliases, changes to an alias's parent): In
  an alias entry, set only the values that differ from the parent's, such as
  its own `endpoint`, `meta-info.maintainer-email`, `meta-info.vendor-id` or
  media types. Repeating the parent's capabilities in the alias is asked to be
  removed.
- `breaking-alias-parent-switch` (changes to an alias's parent or params):
  Switching a bidder code between alias and standalone, or changing its
  parent, is a breaking change when its effective params change. Such a change
  is merged only in a major release.

What the published docs also require:

- `java-generic-alias` (new adapters, ports): If the bidder only forwards the
  OpenRTB request to its endpoint, define it as an alias of the `generic`
  adapter instead of writing a bidder class, and still add its integration
  test. Docs:
  [porting guide](docs/developers/bid-adapter-porting-guide.md#specific-rules-and-tips-for-porting),
  [code reviews](docs/developers/code-reviews.md#review-priorities).

## Endpoint

- `endpoint-reachable` (new adapters, aliases, changes to the endpoint): Make
  every endpoint you declare live: it answers a plain POST
  (`curl -i --location --request POST <endpoint>`). An error status such as 400
  counts as an answer; an unresolvable host or a 404 does not.
- `auction-reaches-bidder` (new adapters, aliases, changes to the endpoint or
  request code): Make sure a simple auction sent through the server reaches
  your bidder's server. An error status or a 204 with no body is an expected
  answer to such a test request.
- `endpoint-host-fixed` (new adapters, aliases, changes to the endpoint or
  params): Keep the endpoint host fixed. Put macros and bidder params in the
  URL path or query string, not the host; never make the host fully dynamic.
  Docs: [code reviews](docs/developers/code-reviews.md#review-priorities),
  [porting guide](docs/developers/bid-adapter-porting-guide.md#specific-rules-and-tips-for-porting).
- `endpoint-subdomain-closed-set` (new adapters, aliases, changes to the
  endpoint or params): If a subdomain varies per request, take its value from
  a small closed set, chosen through a bidder param declared as an enum.
- `endpoint-https` (new adapters, aliases, changes to the endpoint): Prefer an
  https endpoint. The server also accepts http.
- `gzip-support-known` (new adapters, aliases, changes to the endpoint): Say
  whether your endpoint accepts gzip-compressed request bodies. If it does, set
  `endpoint-compression: gzip` in the YAML.
- `openrtb-fields-where-endpoint-reads` (new adapters, changes to YAML
  settings): Make sure your endpoint reads the privacy fields (GDPR, consent, US
  privacy), schain and eids where your declared OpenRTB version puts them:
  top-level under 2.6 (`regs.gdpr`, `user.consent`, `source.schain`,
  `user.eids`), their `ext` locations otherwise. GPP stays at `regs.gpp` either
  way.

What the published docs also require:

- `java-no-region-param-required` (new adapters, aliases, changes to the
  endpoint or params): Do not require a region or data-center param from
  publishers. A region param may be optional, with a default. Docs:
  [code reviews](docs/developers/code-reviews.md#review-priorities),
  [PR template](.github/pull_request_template.md).
- `test-bids` (new adapters, aliases): Provide a way to get test bids for each
  media type you support: answer the OpenRTB `test: 1` flag with bids, or
  document a set of test params. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-parameters).

## Bidder params

- `params-schema-matches-struct` (new adapters, changes to params): Make the
  params schema (`src/main/resources/static/bidder-params/<bidder>.json`) and
  the `ExtImp<Bidder>` class describe the same params, with the same names and
  compatible types.
- `params-schema-required-are-properties` (new adapters, changes to params):
  Make every name in the schema's `required` list one of its `properties`.
- `params-closed-set-enum` (new adapters, changes to params): Declare a param
  that takes one of a closed set of values as an `enum` in the schema, rather
  than accepting any string and checking it in code.
- `breaking-newly-required-param` (changes to params): Making an existing param
  required is a breaking change, merged only in a major release. To replace a
  param, accept both for a release instead.
- `breaking-param-type-change` (changes to params): Changing an existing
  param's type is a breaking change, merged only in a major release.

What the published docs also require:

- `params-schema-file` (new adapters): Create the schema file even if you take
  no params, with a `title` and `description` that name your bidder. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-parameters).
- `params-no-openrtb-duplicates` (new adapters, changes to params): Do not take
  as params what OpenRTB or a Prebid convention already carries: first party
  data, floors, schain, video settings, referrer, or consent. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-parameters).
- `params-consistent-with-prebidjs` (new adapters, aliases, changes to params):
  Keep the params (and aliases) consistent with your Prebid.js and Prebid
  Server Go adapters. Docs:
  [module rules](https://docs.prebid.org/dev-docs/module-rules.html#bidder-adapter-rules).

What reviewers also ask for:

- `java-ext-imp-class` (new adapters, changes to params): Make `ExtImp<Bidder>`
  an immutable Lombok class (`@Value(staticConstructor = "of")`, or `@Builder`
  for more than four fields) with Java field names; add `@JsonProperty` only
  where the JSON name differs from the snake-case name the project's mapper
  derives, and no annotation that does nothing.

## Building requests (`makeHttpRequests`)

- `no-redundant-param-checks` (new adapters, changes to request code): Do not
  re-check bidder params that the schema already enforces, such as a required
  field.
- `no-repeat-core-work` (new adapters, changes to request code): Do not repeat
  validation or mapping that the core does before calling your bidder, such as
  validating the endpoint URL again after `Uri.of` or `HttpUtil.validateUrl`,
  or validating banner and video objects.
- `no-check-undeclared-media-types` (new adapters, changes to request code or
  media types): Do not check for media types your YAML does not declare: the
  server removes them before calling your bidder.
- `no-check-declared-platform` (new adapters, changes to request code or media
  types): Do not check that the request carries a platform (site, app or dooh)
  your YAML declares: the server calls your bidder only for a declared
  platform.
- `no-check-empty-imps` (new adapters, changes to request code): Do not check
  for a request with no impressions: the server calls your bidder only with at
  least one valid impression.
- `shared-memory-not-mutated` (new adapters, changes to request code or
  response code): Do not modify data shared with other bidders. The OpenRTB
  model objects are immutable (build changed copies with `toBuilder()`), but
  `ObjectNode` extensions are not: `deepCopy()` an ext before you change it.
- `request-content-type` (new adapters, changes to request code): Start from
  `HttpUtil.headers()`, which sets `Content-Type` and `Accept`, or
  `BidderUtil.defaultRequest(...)` for a plain request.
- `app-headers-forwarded` (new adapters, changes to request code or media
  types): If you declare app support, forward the device's User-Agent and IP
  (`HttpUtil.USER_AGENT_HEADER`, `HttpUtil.X_FORWARDED_FOR_HEADER`) to your
  endpoint as headers.

What the published docs also require:

- `core-network-only` (new adapters, changes to request code): Make every call
  to your servers through the requests `makeHttpRequests` returns: open no
  HTTP connections yourself, and call no endpoint for anything but the
  auction. Docs:
  [code reviews](docs/developers/code-reviews.md#review-priorities),
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#makehttprequests).
- `java-no-blocking-no-state` (new adapters, changes to request code or
  response code): Write no blocking code, and keep no mutable state in the
  bidder: one instance serves every request. Docs:
  [porting guide](docs/developers/bid-adapter-porting-guide.md#specific-rules-and-tips-for-porting).
- `request-currency` (new adapters, changes to request code): If your endpoint
  bids in one currency, set `cur` to it instead of forwarding the publisher's,
  and convert floors with `CurrencyConversionService` before you send
  `bidfloor` and `bidfloorcur`; otherwise forward both as they are. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#currency).
- `java-error-imp-ids` (new adapters, changes to request code): When you drop
  an imp, report it with `BidderError.of(message, type, impIds)` so the error
  names the imps it covers. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#better-analytics).
- `no-own-tids` (new adapters, changes to request code): Do not create your own
  transaction ids or overwrite the `tid`s Prebid supplies. Docs:
  [module rules](https://docs.prebid.org/dev-docs/module-rules.html#bidder-adapter-rules).

What reviewers also ask for:

- `java-uri-template` (new adapters, changes to the endpoint or request code):
  Parse the endpoint once with `Uri.of` in the constructor, keep macro names in
  constants, fill them with `replaceMacro` and add optional query params with
  `addQueryParam` (it skips `null` values). The template escapes values; never
  concatenate param values into a URL.
- `java-multi-imp-params` (new adapters, changes to request code or params):
  When a bidder param ends up in the URL or at request level, decide what
  happens when imps disagree: group imps by that value and send one request
  per group, or report an error for the imps that do not match. Never silently
  use the first imp's value.
- `java-openrtb-header` (new adapters, changes to request code): Send
  `HttpUtil.X_OPENRTB_VERSION_HEADER` with the version your YAML declares, and
  take the version from one place.

## Handling responses (`makeBids`)

- `no-check-empty-response` (new adapters, changes to response code): Do not
  add checks for a response with no seatbids or no bids beyond the usual
  `CollectionUtils.isEmpty(bidResponse.getSeatbid())` guard: the core already
  handles an empty body.
- `makebids-every-seatbid` (new adapters, changes to response code): Read every
  seatbid in your server's response, not only the first.
- `burl-auction-price` (new adapters, changes to response code): If you
  substitute `${AUCTION_PRICE}` in `adm` and `nurl`, substitute it in `burl`
  too.
- `bid-prices-net` (new adapters, aliases): Return net prices. Neither your
  docs page nor your PR should say that the bids your endpoint returns carry
  gross prices.
- `errors-returned-with-bids` (new adapters, changes to request code or
  response code): Return your errors together with the bids you could build
  (`Result.of(values, errors)`), dropping neither. One bad bid or imp must not
  discard the rest.

What the published docs also require:

- `required-bid-fields` (new adapters, changes to response code): Give every
  bid a creative id (`crid`), an `id`, the `impid` of an imp in the request, a
  net price, and a bid type mapped from your server's response (`mtype`), not
  guessed from the imp. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#response).
- `response-currency` (new adapters, changes to response code): Pass the
  response's currency to `BidderBid.of(...)`; the server converts to the
  publisher's currency and assumes USD when it is missing. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#currency).
- `bid-metadata` (new adapters, changes to response code): Fill the bid
  metadata, advertiser domains and the demand chain in particular. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#metadata).

What reviewers also ask for:

- `java-status-handled-by-core` (new adapters, changes to response code): Do
  not check the HTTP status in `makeBids`: the core handles 204 and error
  statuses before calling it, so a status check or a status-dependent branch
  there never runs.
- `java-bid-type-mtype` (new adapters, changes to response code): Set each
  bid's type from `bid.getMtype()` (1 banner, 2 video, 3 audio, 4 native;
  `BidderUtil.getBidType` exists for the imp-based fallback), handle a `null`
  `mtype`, and report an unsupported value as `badServerResponse` while keeping
  the other bids. Use an imp-based fallback only for an imp with exactly one
  format.

## Java code

- `java-jackson-mapper` (new adapters, changes to request code or response
  code): Decode and encode with the injected `JacksonMapper` (`decodeValue`,
  `encodeToBytes`, `mapper().convertValue` with a `TypeReference`), never a new
  `ObjectMapper`.
- `no-needless-json-roundtrips` (new adapters, changes to request code or
  response code): Do not convert JSON more often than you need to, and do not
  build the outgoing request twice.
- `marshal-errors-returned` (new adapters, changes to request code or response
  code): Catch the exceptions your conversions can throw (`DecodeException`,
  `IllegalArgumentException` from `convertValue`) where you can turn them into
  a `BidderError`, and never swallow them.
- `error-construction` (new adapters, changes to request code or response
  code): Report errors as `BidderError`: `badInput` for a problem in the
  incoming request or imp, `badServerResponse` for a response you cannot use.
  Within the bidder, throw `PreBidException` from helpers and catch it where
  the error is collected; do not use exceptions for ordinary control flow.
- `nil-checks` (new adapters, changes to request code or response code): Guard
  values that can be null (`Objects::nonNull` in streams over seatbids and
  bids, `ObjectUtils`, `CollectionUtils.isEmpty`), and drop checks for values
  that cannot be null at that point.
- `use-core-helpers` (new adapters, changes to request code or response code):
  Use the helpers the project provides instead of your own versions:
  `BidderUtil.defaultRequest`, `BidderUtil.impIds`,
  `BidderUtil.shouldConvertBidFloor`, `HttpUtil.headers`,
  `HttpUtil.addHeaderIfValueIsNotEmpty`, `Uri`.

What reviewers also ask for:

- `java-follow-existing-structure` (new adapters, ports): Write the bidder like
  the existing ones: a `makeHttpRequests` that loops over imps, parses params,
  modifies the imp and collects errors, then builds requests; a `makeBids`
  that decodes the response and streams seatbids into `BidderBid`s. Use
  `GenericBidder` and the guide's sample bidder as references. Docs:
  [code style](docs/developers/code-style.md#bidder-implementation),
  [porting guide](docs/developers/bid-adapter-porting-guide.md#what-does-having-a-similar-structure-to-existing-adapters-mean).
- `java-method-call-order` (every adapter PR, core PRs): Place methods in call
  order: a public method, then the private methods it calls, in the order it
  calls them; in tests, keep tests above the private factory methods.
- `java-code-style` (every adapter PR, core PRs): Follow the
  [code style](docs/developers/code-style.md): lines up to 120 characters, no
  wildcard imports, `final` variables, explicit types (no `var`), no `);`
  alone on a line, a parameter list chopped down when it wraps, and an empty
  line after a multi-line method declaration.
- `java-dto-immutability` (every adapter PR, core PRs): Make DTOs immutable
  with Lombok (`@Value(staticConstructor = "of")`, `@Builder(toBuilder = true)`
  for larger ones), and keep separate DTOs for the incoming and the outgoing
  `imp.ext` when they differ.
- `java-optional-and-streams` (every adapter PR, core PRs): Use `Optional` to
  chain a computation, not as a replacement for a single null check, and
  prefer `Optional.ofNullable` where the value can be null. Use streams where
  they read better than a loop, with `.toList()`.

## Tests

- `json-tests-pass` (new adapters, changes to request code, response code or
  tests): Make the bidder's unit tests and its integration test pass.
- `test-endpoint-fake` (new adapters): Build the bidder in unit tests with an
  obviously fake endpoint (such as `https://test.endpoint.example`), never a
  real host, account id or token. Docs:
  [code style](docs/developers/code-style.md#real-data-in-tests).
- `unmarshal-errors-covered` (new adapters, changes to tests, request code or
  response code): Cover the error paths in unit tests: an `imp.ext` whose
  bidder params cannot be read, and a response body that cannot be decoded.
- `exemplary-per-media-type` (new adapters, changes to media types or tests):
  Cover each media type and platform you declare in unit tests, one bid type
  per test.
- `consistent-fixtures` (new adapters, changes to tests): Make each test match
  what it claims to test: its name says what it tests
  (`makeBidsShouldReturnVideoBidWhenMtypeIsVideo`), it tests one thing, and no
  test duplicates another.
- `mock-bids-like-live` (new adapters, changes to the endpoint, request code or
  params): Give the integration test's mock response the bid shape your live
  endpoint returns: `mtype` and currency as your endpoint sends them.
- `multi-format-mtype-fixture` (new adapters, changes to tests, request code or
  response code): If the bidder sets a bid's type from `mtype`, test a
  multi-format imp with a bid carrying `mtype`, and a bid with no `mtype`.
- `mixed-valid-invalid-bids-fixture` (new adapters, changes to tests, request
  code or response code): Test a response that mixes valid and invalid bids,
  showing the valid bids are still returned with an error for the others.

What the published docs also require:

- `java-integration-test` (new adapters, aliases of `generic`, ports): Add an
  integration test in `src/test/java/org/prebid/server/it/` with its four JSON
  files and its `test-application.properties` lines pointing at
  `http://localhost:8090`: one imp, one media type, the happy path. Test
  headers, macros and every other case in unit tests. Docs:
  [code style](docs/developers/code-style.md#bidder-smoke-tests),
  [porting guide](docs/developers/bid-adapter-porting-guide.md#porting-requirements).

What reviewers also ask for:

- `java-unit-test-style` (every adapter PR, core PRs): Write tests as given,
  when, then; one behaviour per test, named for it; tests grouped by the method
  they cover; assertions with AssertJ `extracting` and on whole `BidderBid`
  objects; checks of the request's URI, headers, payload and `impIds`; and
  `givenBidRequest(UnaryOperator<...>)`-style factory methods rather than
  rebuilding the same request in every test. Docs:
  [code style](docs/developers/code-style.md#tests).

## User sync

- `usersync-cookie-sync-entry` (new adapters, aliases, changes to user sync):
  If you declare user sync, make sure a `/cookie_sync` request naming your
  bidder returns a sync URL for it.
- `usersync-redirect-reaches-setuid` (new adapters, aliases, changes to user
  sync): Make a redirect sync URL answer promptly with a 302 (not a hang, a 200
  or a 204), with redirects that end at the setuid URL exactly as the server
  supplied it (`{redirect_url}`), and the user id macro replaced by your real
  user id.
- `usersync-cookie-entry` (new adapters, aliases, changes to user sync): After
  the sync reaches setuid, the `uids` cookie holds an entry for your bidder
  with the user id you sent.
- `usersync-iframe-sets-cookie` (new adapters, aliases, changes to user sync):
  Make an iframe sync URL answer promptly (not a hang or a 404) with markup
  that calls the setuid URL exactly as the server supplied it, with your user
  id.
- `usersync-iframe-page-cost` (new adapters, aliases, changes to user sync):
  Keep any extra syncing inside your iframe page light, so it does not slow
  the page.
- `usersync-gpp-macros` (new adapters, aliases, changes to user sync): Pass
  the privacy values the server supplies in your usersync URL, GPP included,
  in Java's macro syntax: `{gdpr}`, `{gdpr_consent}`, `{us_privacy}`, `{gpp}`
  and `{gpp_sid}`. Go's `{{.GDPR}}`-style macros do not work here.

What the published docs also require:

- `java-cookie-family-name` (new adapters, changes to user sync): Set
  `usersync.cookie-family-name` to your bidder code. Docs:
  [bidder guide](https://docs.prebid.org/prebid-server/developers/add-new-bidder-java.html#bidder-config-yaml).
- `sync-through-prebid` (new adapters, changes to user sync): Set cookies and
  fire pixels or iframes only through the server's user sync, never directly.
  Docs: [module rules](https://docs.prebid.org/dev-docs/module-rules.html#global-module-rules).

## Documentation (prebid.github.io)

- `docs-pr-linked` (new adapters, aliases, changes to media types or the GVL
  id): For a new bidder or alias, or a change to media types, app support or
  GVL id that leaves the docs page out of date, open a docs PR in
  prebid/prebid.github.io and link it from the PR description or a comment.
  A port can link the existing page instead.
- `docs-pbs-true` (new adapters, aliases): Set `pbs: true` on your bidder's
  docs page.
- `docs-list-pbs-params` (new adapters, aliases, changes to params): List the
  Prebid Server bidder params on the docs page, not only the Prebid.js ones.
- `docs-param-case` (new adapters, changes to params): Write param names on
  the docs page in the same case as the params schema.
- `docs-params-agree` (new adapters, aliases, changes to params): Mark the same
  params required on the docs page as in the params schema, with compatible
  types.
- `docs-front-matter-current` (new adapters, aliases, changes to media types or
  the GVL id): Keep the docs page front matter (`media_types`,
  `pbs_app_supported`, `gvl_id`) in step with your YAML.
- `alias-docs-page` (aliases): Give an alias its own docs page.
- `alias-docs-inherited` (aliases, changes to an alias's parent): Make an
  alias's docs page match what it inherits from its parent, bidder params in
  particular, plus its own overrides.

## Go/Java parity

Prebid Server Go and Prebid Server Java run the same bidders for different
hosts, and publishers expect the same behaviour from both. Reviewers compare a
Java adapter with its Go counterpart on almost every port.

- `java-feature-parity` (ports, changes to request code or response code): Give
  the Java adapter the same functionality as the Go adapter: the same requests
  (URL, headers, body changes such as which `imp.ext` fields are kept or
  cleared), the same bid type logic, and the same errors where both servers
  can produce them. Some Go errors from decoding JSON in place do not arise in
  Java, which receives decoded objects. Docs:
  [porting guide](docs/developers/bid-adapter-porting-guide.md#porting-requirements).
- `java-config-parity` (ports, changes to YAML settings): Match the Go
  bidder-info: the same endpoint and sync URLs (in Java's macro syntax), the
  same media types per platform, the same GVL id, the same OpenRTB version,
  the same `modifying-vast-xml-allowed`. Do not copy the Go file as is: the
  two formats differ.
- `java-params-parity` (ports, changes to params): Use the same params schema
  as the Go adapter, descriptions included, and the same required params.
- `java-explain-differences` (ports): Say in the PR description where the Java
  adapter differs from the Go one and why, and link the Go PR it ports.
- `review-java-parity` (new adapters, changes to request code or response code):
  When you change a bidder that exists in both servers, say whether the
  matching change for the other server is planned, so the two do not drift.

## Core PRs

What reviewers also ask for:

- `java-core-tests` (core PRs): Test every new branch in unit tests, and add or
  extend a functional test (Groovy, under `src/test/groovy/.../functional`)
  for behaviour a host or publisher sees. Name functional tests "PBS should
  ..." after the behaviour, use `given`/`when`/`then`/`and` blocks with
  descriptions, clean up the containers and accounts a test creates, and use
  constants or random values (`PBSUtils`) instead of magic numbers.
- `java-core-config` (core PRs): Name new configuration keys in kebab case,
  give them defaults, and inject dependencies directly rather than relying on
  bean ordering.
- `java-core-reuse` (core PRs): Reuse the project's utilities and existing
  classes (Apache Commons, `HttpUtil`, existing services) instead of new
  helpers, and keep the Vert.x future style the code base uses.
- `java-core-compat` (core PRs): A change of default behaviour is a breaking
  change and waits for a major release.

## Prebid Server modules

What the published docs also require:

- `module-layout` (module PRs): Put the module under `extra/modules/` with a
  standard Maven layout and its own `pom.xml`, add it to the modules build,
  and follow the project code style. Docs:
  [module guide](https://docs.prebid.org/prebid-server/developers/add-a-module-java.html#module-directory-layout).
- `module-readme` (module PRs): Add a `README.md` at the module's root
  describing what it does, with links to external documentation and
  maintainer contact details, and add its page under
  `prebid-server/pbs-modules` in prebid/prebid.github.io. Docs:
  [module guide](https://docs.prebid.org/prebid-server/developers/add-a-module-java.html#adding-module-documentation).
- `module-no-blocking` (module PRs): Do not block the main thread; apply
  results asynchronously. Docs:
  [module guide](https://docs.prebid.org/prebid-server/developers/add-a-module-java.html#do-not-block-the-main-thread).
- `module-hook-coverage` (module PRs): Cover each hook the module implements
  at least 90% with unit tests. Docs:
  [module guide](https://docs.prebid.org/prebid-server/developers/add-a-module-java.html#testing).
- `module-rules-apply` (module PRs): Follow the global module rules: load no
  outside code, use the server's functions for external communication,
  support several concurrent instances, and give a group maintainer mailbox.
  Docs: [module rules](https://docs.prebid.org/dev-docs/module-rules.html#global-module-rules).
