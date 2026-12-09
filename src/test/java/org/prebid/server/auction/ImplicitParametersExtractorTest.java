package org.prebid.server.auction;

import de.malkusch.whoisServerList.publicSuffixList.PublicSuffixList;
import de.malkusch.whoisServerList.publicSuffixList.PublicSuffixListFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.auction.model.ClientIpHeader;
import org.prebid.server.auction.model.ClientIpHeaderFormat;
import org.prebid.server.exception.PreBidException;
import org.prebid.server.model.CaseInsensitiveMultiMap;
import org.prebid.server.model.HttpRequestContext;
import org.prebid.server.util.HttpUtil;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

@ExtendWith(MockitoExtension.class)
public class ImplicitParametersExtractorTest {

    private final PublicSuffixList psl = new PublicSuffixListFactory().build();

    private ImplicitParametersExtractor extractor;

    @BeforeEach
    public void setUp() {
        extractor = new ImplicitParametersExtractor(psl);
    }

    @Test
    public void refererFromShouldReturnRefererFromRefererHeader() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.REFERER_HEADER, "http://example.com")
                        .build())
                .queryParams(CaseInsensitiveMultiMap.empty())
                .build();

        // when and then
        assertThat(extractor.refererFrom(httpRequest)).isEqualTo("http://example.com");
    }

    @Test
    public void refererFromShouldReturnRefererFromRefererHeaderIfUrlOverrideParamBlank() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.REFERER_HEADER, "http://example.com")
                        .build())
                .queryParams(CaseInsensitiveMultiMap.builder()
                        .add("url_override", "")
                        .build())
                .build();

        // when and then
        assertThat(extractor.refererFrom(httpRequest)).isEqualTo("http://example.com");
    }

    @Test
    public void refererFromShouldReturnRefererFromRequestParamIfUrlOverrideParamExists() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .queryParams(CaseInsensitiveMultiMap.builder()
                        .add("url_override", "http://exampleoverrride.com")
                        .build())
                .build();

        // when and then
        assertThat(extractor.refererFrom(httpRequest)).isEqualTo("http://exampleoverrride.com");
    }

    @Test
    public void refererFromShouldReturnRefererWithHttpSchemeIfUrlOverrideParamDoesNotContainScheme() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .queryParams(CaseInsensitiveMultiMap.builder()
                        .add("url_override", "example.com")
                        .build())
                .build();

        // when and then
        assertThat(extractor.refererFrom(httpRequest)).isEqualTo("http://example.com");
    }

    @Test
    public void refererFromShouldReturnRefererWithHttpSchemeIfRefererHeaderDoesNotContainScheme() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.REFERER_HEADER, "example.com")
                        .build())
                .queryParams(CaseInsensitiveMultiMap.empty())
                .build();

        // when and then
        assertThat(extractor.refererFrom(httpRequest)).isEqualTo("http://example.com");
    }

    @Test
    public void domainFromShouldFailIfHostIsNull() {
        assertThatCode(() -> extractor.domainFrom(null))
                .isInstanceOf(PreBidException.class)
                .hasMessage("Host is not defined or can not be derived from request");
    }

    @Test
    public void domainFromShouldFailIfDomainCouldNotBeDerivedFromHost() {
        assertThatCode(() -> extractor.domainFrom("domain"))
                .isInstanceOf(PreBidException.class)
                .hasMessage("Cannot derive eTLD+1 for host domain");
    }

    @Test
    public void domainFromShouldDeriveDomainFromHost() {
        assertThat(extractor.domainFrom("example.com")).isEqualTo("example.com");
    }

    @Test
    public void domainFromShouldDeriveDomainFromHostWithSubdomain() {
        assertThat(extractor.domainFrom("subdomain.example.com")).isEqualTo("example.com");
    }

    @Test
    public void ipFromShouldReturnIpFromHeadersAndRemoteAddress() {
        // given
        final CaseInsensitiveMultiMap headers = CaseInsensitiveMultiMap.builder()
                .add("True-Client-IP", "192.168.144.1 ")
                .add("X-Forwarded-For", "192.168.144.2 , 192.168.144.3 ")
                .add("X-Real-IP", "192.168.144.4 ")
                .add("X-Device-IP", "192.168.144.5")
                .build();
        final String remoteHost = "192.168.144.6";

        // when and then
        assertThat(extractor.ipFrom(headers, remoteHost)).containsExactly(
                "192.168.144.1", "192.168.144.2", "192.168.144.3", "192.168.144.4", "192.168.144.5", remoteHost);
    }

    @Test
    public void ipFromShouldNotReturnNullsAndEmptyValues() {
        // given
        final CaseInsensitiveMultiMap headers = CaseInsensitiveMultiMap.builder()
                .add("X-Real-IP", " ")
                .build();
        final String remoteHost = "192.168.144.5";

        // when and then
        assertThat(extractor.ipFrom(headers, remoteHost)).containsExactly("192.168.144.5");
    }

    @Test
    public void ipFromShouldReadOnlyConfiguredHeadersInOrder() {
        // given
        extractor = new ImplicitParametersExtractor(psl, List.of(
                ClientIpHeader.of("X-Azure-ClientIP", null),
                ClientIpHeader.of("X-Forwarded-For", ClientIpHeaderFormat.IP)));
        final CaseInsensitiveMultiMap headers = CaseInsensitiveMultiMap.builder()
                .add("True-Client-IP", "192.168.144.1")
                .add("X-Forwarded-For", "192.168.144.2")
                .add("X-Azure-ClientIP", "192.168.144.3")
                .build();

        // when and then
        assertThat(extractor.ipFrom(headers, "192.168.144.5"))
                .containsExactly("192.168.144.3", "192.168.144.2", "192.168.144.5");
    }

    @Test
    public void ipFromShouldStripPortsFromIpPortHeaders() {
        // given
        extractor = new ImplicitParametersExtractor(psl, List.of(
                ClientIpHeader.of("CloudFront-Viewer-Address", ClientIpHeaderFormat.IP_PORT),
                ClientIpHeader.of("X-Forwarded-For", ClientIpHeaderFormat.IP_PORT)));
        final CaseInsensitiveMultiMap headers = CaseInsensitiveMultiMap.builder()
                .add("CloudFront-Viewer-Address", "2600:1f18::7:46532")
                .add("X-Forwarded-For", "203.0.113.7:5000, [2600:1f18::8]:5001")
                .build();

        // when and then
        assertThat(extractor.ipFrom(headers, null))
                .containsExactly("2600:1f18::7", "203.0.113.7", "2600:1f18::8");
    }

    @Test
    public void ipFromShouldNotStripPortsFromIpHeaders() {
        // given
        final CaseInsensitiveMultiMap headers = CaseInsensitiveMultiMap.builder()
                .add("X-Forwarded-For", "203.0.113.7:5000")
                .build();

        // when and then
        assertThat(extractor.ipFrom(headers, null)).containsExactly("203.0.113.7:5000");
    }

    @Test
    public void creationShouldFailOnHeaderWithNoName() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new ImplicitParametersExtractor(psl, List.of(ClientIpHeader.of(" ", ClientIpHeaderFormat.IP))));
    }

    @Test
    public void uaFromShouldReturnUaFromUserAgentHeader() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.USER_AGENT_HEADER, " user agent ")
                        .add(HttpUtil.X_DEVICE_USER_AGENT_HEADER, " device user agent ")
                        .build())
                .build();

        // when and then
        assertThat(extractor.uaFrom(httpRequest)).isEqualTo("user agent");
    }

    @Test
    public void uaFromShouldReturnUaFromXDeviceUserAgentHeader() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.X_DEVICE_USER_AGENT_HEADER, " device user agent ")
                        .build())
                .build();

        // when and then
        assertThat(extractor.uaFrom(httpRequest)).isEqualTo("device user agent");
    }

    @Test
    public void secureFromShouldReturnOneIfXForwardedProtoIsHttps() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add("X-Forwarded-Proto", "https")
                        .build())
                .build();

        // when and then
        assertThat(extractor.secureFrom(httpRequest)).isEqualTo(1);
    }

    @Test
    public void secureFromShouldReturnOneIfConnectedViaSSL() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.empty())
                .scheme("https")
                .build();

        // when and then
        assertThat(extractor.secureFrom(httpRequest)).isEqualTo(1);
    }

    @Test
    public void secureFromShouldReturnNull() {
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.empty())
                .build();
        assertThat(extractor.secureFrom(httpRequest)).isNull();
    }

    @Test
    public void gpcFromShouldReturn1OnInteger() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.SEC_GPC_HEADER, "1")
                        .build())
                .build();

        // when
        final String gpc = extractor.gpcFrom(httpRequest);

        // then
        assertThat(gpc).isEqualTo("1");
    }

    @Test
    public void gpcFromShouldReturn1OnString() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.builder()
                        .add(HttpUtil.SEC_GPC_HEADER, "\"1\"")
                        .build())
                .build();

        // when
        final String gpc = extractor.gpcFrom(httpRequest);

        // then
        assertThat(gpc).isEqualTo("1");
    }

    @Test
    public void gpcFromShouldReturnNull() {
        // given
        final HttpRequestContext httpRequest = HttpRequestContext.builder()
                .headers(CaseInsensitiveMultiMap.empty())
                .build();

        // when
        final String gpc = extractor.gpcFrom(httpRequest);

        // then
        assertThat(gpc).isNull();
    }
}
