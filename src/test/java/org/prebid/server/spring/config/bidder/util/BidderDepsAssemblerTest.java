package org.prebid.server.spring.config.bidder.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.prebid.server.auction.versionconverter.OrtbVersion;
import org.prebid.server.bidder.Bidder;
import org.prebid.server.bidder.BidderInstanceDeps;
import org.prebid.server.spring.config.bidder.model.BidderConfigurationProperties;
import org.prebid.server.spring.config.bidder.model.CompressionType;
import org.prebid.server.spring.config.bidder.model.Debug;
import org.prebid.server.spring.config.bidder.model.MediaType;
import org.prebid.server.spring.config.bidder.model.MetaInfo;
import org.prebid.server.spring.config.bidder.model.Ortb;

import java.util.List;
import java.util.Map;

import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@ExtendWith(MockitoExtension.class)
public class BidderDepsAssemblerTest {

    @Mock
    private Bidder<?> bidder;

    @Test
    public void assembleShouldHideFloorsByDefault() {
        // given
        final BidderConfigurationProperties config = givenConfig(null, Map.of("meta-info.vendor-id", 1));

        // when
        final List<BidderInstanceDeps> result = assemble(config);

        // then
        assertThat(result)
                .extracting(BidderInstanceDeps::getName, deps -> deps.getBidderInfo().isPriceFloorsVisible())
                .containsExactly(tuple("bidder", false), tuple("alias", false));
    }

    @Test
    public void assembleShouldInheritFloorsVisibilityForAlias() {
        // given
        final BidderConfigurationProperties config = givenConfig(true, Map.of("meta-info.vendor-id", 1));

        // when
        final List<BidderInstanceDeps> result = assemble(config);

        // then
        assertThat(result)
                .extracting(BidderInstanceDeps::getName, deps -> deps.getBidderInfo().isPriceFloorsVisible())
                .containsExactly(tuple("bidder", true), tuple("alias", true));
    }

    @Test
    public void assembleShouldAllowAliasToOverrideFloorsVisibility() {
        // given
        final BidderConfigurationProperties config = givenConfig(true, Map.of(
                "meta-info.vendor-id", 1,
                "price-floors-visible", false));

        // when
        final List<BidderInstanceDeps> result = assemble(config);

        // then
        assertThat(result)
                .extracting(BidderInstanceDeps::getName, deps -> deps.getBidderInfo().isPriceFloorsVisible())
                .containsExactly(tuple("bidder", true), tuple("alias", false));
    }

    private List<BidderInstanceDeps> assemble(BidderConfigurationProperties config) {
        return BidderDepsAssembler.forBidder("bidder")
                .withConfig(config)
                .bidderCreator(ignored -> bidder)
                .assemble()
                .getInstances();
    }

    private static BidderConfigurationProperties givenConfig(Boolean priceFloorsVisible, Map<String, Object> alias) {
        final MetaInfo metaInfo = new MetaInfo();
        metaInfo.setMaintainerEmail("test@email.com");
        metaInfo.setSiteMediaTypes(singletonList(MediaType.BANNER));
        metaInfo.setAppMediaTypes(singletonList(MediaType.BANNER));
        metaInfo.setVendorId(1);

        final Debug debug = new Debug();
        debug.setAllow(true);

        final BidderConfigurationProperties config = new BidderConfigurationProperties();
        config.setEnabled(true);
        config.setOrtbVersion(OrtbVersion.ORTB_2_6);
        config.setEndpoint("https://test.endpoint.com");
        config.setPbsEnforcesCcpa(true);
        config.setModifyingVastXmlAllowed(true);
        config.setDebug(debug);
        config.setMetaInfo(metaInfo);
        config.setEndpointCompression(CompressionType.NONE);
        config.setOrtb(Ortb.of(false));
        config.setAliases(Map.of("alias", alias));
        config.setPriceFloorsVisible(priceFloorsVisible);
        return config;
    }
}
