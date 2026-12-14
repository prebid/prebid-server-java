package org.prebid.server.functional.tests


import org.prebid.server.functional.model.bidder.Openx
import org.prebid.server.functional.model.request.auction.AdServerFloor
import org.prebid.server.functional.model.request.auction.BidRequest
import org.prebid.server.functional.model.request.auction.Imp
import org.prebid.server.functional.model.request.auction.RequestPrebidAdServer
import org.prebid.server.functional.model.request.auction.ShortCircuit
import org.prebid.server.functional.model.response.AdServerDealDebug
import org.prebid.server.functional.model.response.DebugAdServerFloor
import org.prebid.server.functional.model.response.StrippedAdServer
import org.prebid.server.functional.model.response.auction.AdServerDeal
import org.prebid.server.functional.model.response.auction.Bid
import org.prebid.server.functional.model.response.auction.BidExt
import org.prebid.server.functional.model.response.auction.BidResponse
import org.prebid.server.functional.model.response.auction.DerivedFloor
import org.prebid.server.functional.model.response.auction.Prebid
import org.prebid.server.functional.model.response.auction.SeatBid
import org.prebid.server.functional.service.PrebidServerService
import org.prebid.server.functional.testcontainers.PbsConfig
import org.prebid.server.functional.testcontainers.scaffolding.Bidder
import org.prebid.server.functional.testcontainers.scaffolding.CurrencyConversion
import org.prebid.server.functional.util.CurrencyUtil
import org.prebid.server.functional.util.PBSUtils

import static org.prebid.server.functional.model.Currency.EUR
import static org.prebid.server.functional.model.Currency.USD
import static org.prebid.server.functional.model.bidder.BidderName.GENERIC
import static org.prebid.server.functional.model.bidder.BidderName.OPENX
import static org.prebid.server.functional.model.request.auction.AdServerMode.PARALLEL
import static org.prebid.server.functional.model.request.auction.AdServerMode.PRE_AUCTION
import static org.prebid.server.functional.model.request.auction.FloorSource.CPM
import static org.prebid.server.functional.model.request.auction.FloorSource.PRIORITY_ADJUSTED_CPM
import static org.prebid.server.functional.model.response.auction.AdServerDeal.Type.*
import static org.prebid.server.functional.testcontainers.Dependencies.getNetworkServiceContainer

class AdServerExtensionSpec extends BaseSpec {

    private static final Integer DEFAULT_TMAX = 5_000
    private static final Integer AD_SERVER_TMAX = 2_500
    private static final String PBS_SOURCE = "adserver"

    private static final String OPENX_AUCTION_ENDPOINT = "/openx-auction"
    private static final Map<String, String> OPENX_CONFIG = ["adapters.${OPENX}.enabled"            : "true",
                                                             "adapters.${OPENX}.endpoint"           : "$networkServiceContainer.rootUri${OPENX_AUCTION_ENDPOINT}".toString(),
                                                             "adapters.${OPENX}.meta-info.vendor-id": PBSUtils.getRandomNumber(0, 65534).toString()]
    private static final Bidder openXBidder = new Bidder(networkServiceContainer, OPENX_AUCTION_ENDPOINT)
    protected static final PrebidServerService pbsService = pbsServiceFactory.getService(OPENX_CONFIG)

    def "PBS shouldn't add ad server fields to response when disabled in request config"() {
        given: "Bid request with ad server extension disabled"
        def adServerImp = Imp.getDefaultImpression()
        def defaultImp = getOpenXImp()
        def adServerConfig = RequestPrebidAdServer.getDefault().tap {
            it.allowPriority = false
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp, defaultImp], adServerConfig)

        and: "Bid response with ad server deal metadata"
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response for non-priority bidder"
        def otherBidResponse = getResponseWithAdServerDeal(bidRequest.id, defaultImp)
        openXBidder.setResponse(encode(otherBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response shouldn't contain ad server fields"
        assert !response.ext.prebid.adServer
        assert !response.ext.debug.adServer

        and: "PBS should send requests to all selected bidders"
        assert bidder.getBidderRequests(bidRequest.id).size() == bidRequest.imp.size()
    }

    def "PBS should strip deal metadata when bid dealid is null and mode is #adServerMode"() {
        given: "Bid request with ad server extension enabled"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(adServerMode, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with ad server deal metadata and null deal id"
        def adServerDeal = AdServerDeal.getDefault()
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal).tap {
            it.seatbid.first.bid.first.dealid = null
        }
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain ad server fields"
        verifyAll(response.ext.prebid.adServer) {
            mode == adServerMode
            shortCircuited == false
            !derivedFloors
        }

        and: "Response should contain ad server debug phases"
        assert response.ext.debug.adServer.phases.adServerMs != null

        and: "Response should contain stripped metadata for bid without dealid"
        def stripped = response.ext.debug.adServer.stripped
        assert stripped?.size() == 1
        verifyAll(stripped.flatten() as List<StrippedAdServer>) {
            it.seat == [GENERIC]
            it.impId == [adServerImp.id]
            it.bidId == [adServerBidResponse.seatbid.first.bid.first.id]
            it.reason == ["replace"] // TODO replace with actual reason
        }

        and: "Response shouldn't contain skipped bidders and floors in debug"
        verifyAll(response.ext.debug.adServer) {
            !skipped
            !floors
        }

        and: "Response should retain bid without deal metadata"
        verifyAll(response.seatbid.first) {
            seat == GENERIC
            bid.first.impid == adServerImp.id
            !bid.first.ext?.prebid?.deal
        }

        where:
        adServerMode << [PARALLEL, PRE_AUCTION]
    }

    def "PBS should add ad server fields to response when mode is #adServerMode"() {
        given: "Bid request with ad server extension enabled"
        def adServerImp = Imp.getDefaultImpression().tap {
            it.bidFloor = PBSUtils.getRandomPrice()
            it.bidFloorCur = USD
        }
        def defaultImp = getOpenXImp()
        def adServerConfig = RequestPrebidAdServer.getDefault(adServerMode, [GENERIC]).tap {
            it.tmax = PBSUtils.getRandomNumber(1, DEFAULT_TMAX)
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp, defaultImp], adServerConfig)

        and: "Bid response with ad server deal metadata"
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.cpm = adServerImp.bidFloor
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response for non-priority bidder"
        def otherBidResponse = getResponseWithAdServerDeal(bidRequest.id, defaultImp, adServerDeal)
        openXBidder.setResponse(encode(otherBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain ad server fields"
        verifyAll(response.ext.prebid.adServer) {
            mode == PARALLEL
            shortCircuited == false
            !derivedFloors
        }

        and: "Response should contain ad server debug phases"
        def phases = response.ext.debug.adServer.phases
        verifyAll(phases) {
            it.adServerMs != null
            it.biddersMs != null
        }

        and: "Response should contain stripped metadata for non-priority bidder"
        def stripped = response.ext.debug.adServer.stripped
        assert stripped?.size() == 1
        verifyAll(stripped.flatten() as List<StrippedAdServer>) {
            it.seat == [OPENX]
            it.impId == [defaultImp.id]
            it.bidId == [otherBidResponse.seatbid.first.bid.first.id]
            it.reason == ["replace"] // TODO replace with actual reason
        }

        and: "Response shouldn't contain skipped bidders and floors in debug"
        verifyAll(response.ext.debug.adServer) {
            !skipped
            !floors
        }

        and: "PBS should send requests to all selected bidders"
        assert bidder.getBidderRequest(bidRequest.id)
        assert openXBidder.getBidderRequest(bidRequest.id)

        where:
        adServerMode << [null, PARALLEL]
    }

    def "PBS should share global tmax when ad server tmax isn't specified in pre-auction mode"() {
        given: "Bid request with pre-auction mode and without ad server tmax"
        def adServerImp = Imp.getDefaultImpression()
        def defaultImp = getOpenXImp()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.tmax = null
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp, defaultImp], adServerConfig)

        and: "Bid response with ad server deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault()
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response for non-priority bidder"
        def otherBidResponse = getResponseWithAdServerDeal(bidRequest.id, defaultImp, adServerDeal)
        openXBidder.setResponse(encode(otherBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain ad server fields"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
            !derivedFloors
        }

        and: "Response should contain ad server debug phases"
        verifyAll(response.ext.debug.adServer.phases) {
            adServerMs != null
            biddersMs != null
        }

        and: "Response should contain stripped metadata for non-priority bidder"
        verifyAll(response.ext.debug.adServer.stripped) {
            it.seat == [OPENX]
            it.impId == [bidRequest.imp.last.id]
            it.bidId == [otherBidResponse.seatbid.first.bid.first.id]
            it.reason == ["replace"]
        }

        and: "Response shouldn't contain skipped bidders and floors in debug"
        verifyAll(response.ext.debug.adServer) {
            !skipped
            !floors
        }

        and: "PBS should send request with global tmax budget to priority bidder"
        def genericRequest = bidder.getBidderRequest(bidRequest.id)
        assert genericRequest.tmax == bidRequest.tmax

        and: "PBS should send request with global tmax budget to non-priority bidder"
        def openXRequest = openXBidder.getBidderRequest(bidRequest.id)
        assert openXRequest.tmax > 0
        assert openXRequest.tmax <= bidRequest.tmax
    }

    def "PBS should reserve tmax for ad server phase and pass remaining tmax to other bidders"() {
        given: "Bid request with ad server tmax in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def defaultImp = getOpenXImp()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp, defaultImp], adServerConfig).tap {
            it.ext.prebid.adServer.tmax = PBSUtils.getRandomNumber(1000, AD_SERVER_TMAX)
        }

        and: "Bid response with ad server deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault()
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response for non-priority bidder"
        def otherBidResponse = getResponseWithAdServerDeal(bidRequest.id, defaultImp, adServerDeal)
        openXBidder.setResponse(encode(otherBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain ad server fields"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
            !derivedFloors
        }

        and: "Response should contain ad server debug phases"
        verifyAll(response.ext.debug.adServer.phases) {
            adServerMs != null
            biddersMs != null
        }

        and: "Response should contain stripped metadata for non-priority bidder"
        verifyAll(response.ext.debug.adServer.stripped) {
            it.seat == [OPENX]
            it.impId == [bidRequest.imp.last.id]
            it.bidId == otherBidResponse.seatbid.bid.id.flatten()
            it.reason.every()
        }

        and: "Response shouldn't contain skipped bidders and floors in debug"
        verifyAll(response.ext.debug.adServer) {
            !skipped
            !floors
        }

        and: "PBS should send request with reserved tmax to priority bidder"
        def genericRequest = bidder.getBidderRequest(bidRequest.id)
        assert genericRequest.tmax == adServerConfig.tmax

        and: "PBS should send request with remaining tmax to non-priority bidder"
        def openXRequest = openXBidder.getBidderRequest(bidRequest.id)
        assert openXRequest.tmax > 0
        assert openXRequest.tmax <= bidRequest.tmax - adServerConfig.tmax
    }

    def "PBS should time out ad server phase and call other bidders with remaining tmax"() {
        given: "Bid request with ad server tmax in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def defaultImp = getOpenXImp()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp, defaultImp], adServerConfig).tap {
            it.ext.prebid.adServer.tmax = AD_SERVER_TMAX
        }

        and: "Bid response with delay exceeding ad server tmax for priority bidder"
        def adServerDeal = AdServerDeal.getDefault()
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(bidRequest.id, adServerBidResponse, DEFAULT_TMAX)

        and: "Bid response with ad server deal metadata for non-priority bidder"
        def otherBidResponse = getResponseWithAdServerDeal(bidRequest.id, bidRequest.imp.last, adServerDeal)
        openXBidder.setResponse(encode(otherBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain only non-priority bidder bid"
        assert response.seatbid.seat == [OPENX]

        and: "Response should contain ad server fields"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
            !derivedFloors
        }

        and: "Response should contain ad server debug phases"
        verifyAll(response.ext.debug.adServer.phases) {
            adServerMs != null
            biddersMs != null
        }

        and: "Response should contain stripped metadata for non-priority bidder"
        verifyAll(response.ext.debug.adServer.stripped) {
            it.seat == [OPENX]
            it.impId == [bidRequest.imp.last.id]
            it.bidId == otherBidResponse.seatbid.bid.id.flatten()
            it.reason.every()
        }

        and: "Response shouldn't contain skipped bidders and floors in debug"
        verifyAll(response.ext.debug.adServer) {
            !skipped
            !floors
        }

        and: "PBS should send request with reserved tmax to priority bidder"
        def genericRequest = bidder.getBidderRequest(bidRequest.id)
        assert genericRequest.tmax == adServerConfig.tmax

        and: "PBS should send request with remaining tmax to non-priority bidder"
        def openXRequest = openXBidder.getBidderRequest(bidRequest.id)
        assert openXRequest.tmax > 0
        assert openXRequest.tmax <= bidRequest.tmax - adServerConfig.tmax
    }

    def "PBS should retain ad server deal metadata for supported type #dealType"() {
        given: "Bid request with ad server enabled"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with supported deal type"
        def adServerDeal = AdServerDeal.getDefault(dealType)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should retain ad server deal metadata"
        def adServerBid = response.seatbid.find { it.seat == GENERIC }?.bid?.find {
            it.impid == adServerImp.id
        }
        assert adServerBid

        verifyAll(adServerBid.ext.prebid.deal) {
            type == dealType
            source == PBS_SOURCE
        }

        and: "Response shouldn't contain stripped metadata"
        assert !response.ext.debug.adServer.stripped

        where:
        dealType << [
                UNKNOWN,
                SPONSORSHIP,
                RESERVATION,
                NON_RESERVATION,
                HOUSE
        ]
    }

    def "PBS should strip ad server deal metadata for invalid type"() {
        given: "Bid request with ad server enabled"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with invalid deal type"
        def adServerDeal = AdServerDeal.getDefault(INVALID)
        def adServerBidResponse = getResponseWithAdServerDeal(
                bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should retain ad server bid without deal metadata"
        def adServerBid = response.seatbid.find { it.seat == GENERIC }?.bid?.find {
            it.impid == adServerImp.id
        }
        assert adServerBid
        assert adServerBid.ext?.prebid?.deal == null

        and: "Response should contain stripped metadata in debug"
        verifyAll(response.ext.debug.adServer.stripped) {
            it.seat == [GENERIC]
            it.impId == [adServerImp.id]
            it.bidId == adServerBidResponse.seatbid.bid.id.flatten()
            it.reason == ["replace"]
        }
    }

    def "PBS should accept ad server deal metadata without cpm for deal type #dealType"() {
        given: "Bid request with ad server enabled"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: false)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with missing cpm for deal type that doesn't require it"
        def priorityAdjustedCpm = PBSUtils.getRandomPrice()
        def adServerDeal = AdServerDeal.getDefault(dealType).tap {
            it.cpm = null
            it.priorityAdjustedCpm = priorityAdjustedCpm
        }
        def adServerBidResponse = getResponseWithAdServerDeal(
                bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should retain ad server deal metadata"
        def adServerBid = response.seatbid.find { it.seat == GENERIC }?.bid?.find {
            it.impid == adServerImp.id
        }
        assert adServerBid

        verifyAll(adServerBid.ext.prebid.deal) {
            type == dealType
            cpm == null
            priorityAdjustedCpm == priorityAdjustedCpm
            source == PBS_SOURCE
        }

        and: "Response shouldn't contain stripped metadata"
        assert !response.ext.debug.adServer.stripped

        where:
        dealType << [UNKNOWN, NON_RESERVATION, HOUSE]
    }

    def "PBS should strip ad server deal metadata when cpm is missing for deal type #dealType"() {
        given: "Bid request with floor enabled in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with missing cpm for deal type requiring it"
        def adServerDeal = AdServerDeal.getDefault(dealType).tap {
            it.cpm = null
            it.priorityAdjustedCpm = PBSUtils.getRandomPrice()
        }
        def adServerBidResponse = getResponseWithAdServerDeal(
                bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should retain ad server bid without deal metadata"
        def adServerBid = response.seatbid.find { it.seat == GENERIC }?.bid?.find {
            it.impid == adServerImp.id
        }
        assert adServerBid
        assert adServerBid.ext?.prebid?.deal == null

        and: "Response shouldn't contain derived floors"
        assert !response.ext.prebid.adServer.derivedFloors

        and: "Response should contain stripped metadata in debug"
        verifyAll(response.ext.debug.adServer.stripped) {
            it.seat == [GENERIC]
            it.impId == [adServerImp.id]
            it.bidId == adServerBidResponse.seatbid.bid.id.flatten()
            it.reason == ["replace"]
        }

        where:
        dealType << [SPONSORSHIP, RESERVATION]
    }

    def "PBS should strip ad server deal metadata when priority adjusted CPM is zero or negative"() {
        given: "Bid request with floor enabled in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with negative priority adjusted CPM"
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.type = UNKNOWN
            it.priorityAdjustedCpm = invalidPriorityAdjustedCpm
        }
        def adServerBidResponse = getResponseWithAdServerDeal(
                bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should retain ad server bid without deal metadata"
        def adServerBid = response.seatbid.find { it.seat == GENERIC }?.bid?.find {
            it.impid == adServerImp.id
        }
        assert adServerBid
        assert adServerBid.ext?.prebid?.deal == null

        and: "Response shouldn't contain derived floors"
        assert !response.ext.prebid.adServer.derivedFloors

        and: "Response should contain stripped metadata in debug"
        verifyAll(response.ext.debug.adServer.stripped) {
            it.seat == [GENERIC]
            it.impId == [adServerImp.id]
            it.bidId == adServerBidResponse.seatbid.bid.id.flatten()
            it.reason == ["replace"]
        }

        where:
        invalidPriorityAdjustedCpm << [PBSUtils.getRandomNegativeNumber(), 0]
    }

    def "PBS should raise each imp floor to priority adjusted CPM when floor is enabled and source is #source"() {
        given: "Bid request with floor enabled in pre-auction mode"
        def impFloor = PBSUtils.getRandomPrice(3)
        def openXImp = getOpenXImp()
        def adServerImpFloor = Imp.getDefaultImpression().tap {
            it.bidFloor = impFloor - 1
        }
        def adServerImpLowerFloor = Imp.getDefaultImpression().tap {
            it.bidFloor = impFloor - 2
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true, source: source)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImpFloor, adServerImpLowerFloor, openXImp], adServerConfig)

        and: "Bid response with ad server deal metadata"
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = impFloor
            it.cpm = impFloor + 1
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, [adServerImpFloor, adServerImpLowerFloor], adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response without deal metadata for non-priority bidder"
        openXBidder.setResponse(encode(BidResponse.getDefaultBidResponse(bidRequest)))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain derived floors"
        def adServer = response.ext.prebid.adServer
        verifyAll(adServer) {
            mode == PRE_AUCTION
            derivedFloors == [
                    (adServerImpFloor.id)     : new DerivedFloor(floor: impFloor, currency: USD, bidder: GENERIC),
                    (adServerImpLowerFloor.id): new DerivedFloor(floor: impFloor, currency: USD, bidder: GENERIC)
            ]
        }

        and: "Response shouldn't add short circuited record"
        assert !adServer.shortCircuited

        and: "Response should contain ad server debug floors"
        assert response.ext.debug.adServer.floors == getDebugFloors(bidRequest, adServerBidResponse)

        and: "PBS should keep original imp floors for priority bidder"
        verifyAll(bidder.getBidderRequest(bidRequest.id).imp) {
            find { it.id == adServerImpFloor.id }.bidFloor == adServerImpFloor.bidFloor
            find { it.id == adServerImpLowerFloor.id }.bidFloor == adServerImpLowerFloor.bidFloor
        }

        and: "PBS should raise only ad server imp floors for non-priority bidder"
        verifyAll(openXBidder.getBidderRequest(bidRequest.id).imp) {
            find { it.id == adServerImpFloor.id }.bidFloor == impFloor
            find { it.id == adServerImpLowerFloor.id }.bidFloor == impFloor
            find { it.id == openXImp.id }.bidFloor == openXImp.bidFloor
        }

        where:
        source << [null, PRIORITY_ADJUSTED_CPM]
    }

    def "PBS should raise each imp floor to CPM when floor is enabled and source is CPM"() {
        given: "Bid request with CPM floor source enabled in pre-auction mode"
        def impFloor = PBSUtils.getRandomPrice(3)
        def openXImp = getOpenXImp()
        def adServerImpFloor = Imp.getDefaultImpression().tap {
            it.bidFloor = impFloor - 1
        }
        def adServerImpLowerFloor = Imp.getDefaultImpression().tap {
            it.bidFloor = impFloor - 2
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true, source: CPM)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer(
                [adServerImpFloor, adServerImpLowerFloor, openXImp], adServerConfig)

        and: "Bid response with ad server deal metadata"
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = impFloor
            it.cpm = impFloor + 1
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, [adServerImpFloor, adServerImpLowerFloor], adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response without deal metadata for non-priority bidder"
        openXBidder.setResponse(encode(BidResponse.getDefaultBidResponse(bidRequest)))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain derived floors"
        def adServer = response.ext.prebid.adServer
        verifyAll(adServer) {
            mode == PRE_AUCTION
            derivedFloors == [
                    (adServerImpFloor.id)     : new DerivedFloor(floor: adServerDeal.cpm, currency: USD, bidder: GENERIC),
                    (adServerImpLowerFloor.id): new DerivedFloor(floor: adServerDeal.cpm, currency: USD, bidder: GENERIC)
            ]
        }

        and: "Response shouldn't add short circuited record"
        assert !adServer.shortCircuited

        and: "PBS should keep original imp floors for priority bidder"
        verifyAll(bidder.getBidderRequest(bidRequest.id).imp) {
            find { it.id == adServerImpFloor.id }.bidFloor == adServerImpFloor.bidFloor
            find { it.id == adServerImpLowerFloor.id }.bidFloor == adServerImpLowerFloor.bidFloor
        }

        and: "PBS should raise only ad server imp floors for non-priority bidder"
        verifyAll(openXBidder.getBidderRequest(bidRequest.id).imp) {
            find { it.id == adServerImpFloor.id }.bidFloor == adServerDeal.cpm
            find { it.id == adServerImpLowerFloor.id }.bidFloor == adServerDeal.cpm
            find { it.id == openXImp.id }.bidFloor == openXImp.bidFloor
        }
    }

    def "PBS should fall back to CPM when priority adjusted CPM is absent and source is #source"() {
        given: "Bid request with floor enabled in pre-auction mode"
        def impFloor = PBSUtils.getRandomPrice(2)
        def adServerImp = Imp.getDefaultImpression().tap {
            it.bidFloor = impFloor - 1
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true, source: source)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response without priority adjusted CPM for priority bidder"
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = null
            it.cpm = impFloor
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, [adServerImp], adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain derived floor from CPM"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
            derivedFloors == [(adServerImp.id): new DerivedFloor(floor: adServerDeal.cpm, currency: USD, bidder: GENERIC)]
        }

        and: "Response should contain ad server debug floors"
        assert response.ext.debug.adServer.floors == getDebugFloors(bidRequest, adServerBidResponse)

        where:
        source << [null, PRIORITY_ADJUSTED_CPM]
    }

    def "PBS shouldn't raise imp floors when existing floors equal or exceed deal value"() {
        given: "Bid request with existing floors equal to and higher than deal value"
        def dealValue = PBSUtils.getRandomPrice()
        def adServerImpEqualFloor = Imp.getDefaultImpression().tap {
            it.bidFloor = dealValue
        }
        def adServerImpHigherFloor = Imp.getDefaultImpression().tap {
            it.bidFloor = dealValue + 1
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImpEqualFloor, adServerImpHigherFloor], adServerConfig)

        and: "Bid response with ad server deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = dealValue
            it.cpm = dealValue
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, [adServerImpEqualFloor, adServerImpHigherFloor], adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response shouldn't contain derived floors"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
            !derivedFloors
        }

        and: "Response should contain ad server debug floors"
        assert response.ext.debug.adServer.floors == getDebugFloors(bidRequest, adServerBidResponse)
    }

    def "PBS should raise imp floor to highest trusted deal value on same imp"() {
        given: "Bid request with floor enabled in pre-auction mode"
        def impFloor = PBSUtils.getRandomPrice(3)
        def adServerImp = Imp.getDefaultImpression().tap {
            it.bidFloor = impFloor - 1
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with higher deal first and lower deal second for priority bidder"
        def higherDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = impFloor + 1
            it.cpm = impFloor
        }
        def lowerDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = impFloor
            it.cpm = impFloor + 2
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, [adServerImp], higherDeal)
        def higherBid = adServerBidResponse.seatbid.first.bid.first
        adServerBidResponse.seatbid.first.bid << Bid.getDefaultBid(adServerImp).tap {
            it.ext = new BidExt(prebid: new Prebid(deal: lowerDeal))
        }
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should contain derived floor from highest deal"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
            derivedFloors == [(adServerImp.id): new DerivedFloor(floor: higherDeal.priorityAdjustedCpm, currency: USD, bidder: GENERIC)]
        }

        and: "Response should contain highest deal in debug floors"
        assert response.ext.debug.adServer.floors == [(adServerImp.id): new DebugAdServerFloor(
                floor: adServerImp.bidFloor,
                currency: USD,
                deal: new AdServerDealDebug(
                        bidder: GENERIC,
                        dealId: higherBid.dealid,
                        value: higherDeal.priorityAdjustedCpm))]
    }

    def "PBS should convert deal currency to request currency when deriving imp floor for source #source"() {
        given: "Currency conversion rates configured"
        new CurrencyConversion(networkServiceContainer).setCurrencyConversionRatesResponse()
        def config = PbsConfig.currencyConverterConfig
        def pbsServiceWithCurrency = pbsServiceFactory.getService(config)

        and: "Bid request with floor enabled in pre-auction mode"
        def initialFloor = PBSUtils.getRandomPrice(1, 5)
        def adServerImp = Imp.getDefaultImpression().tap {
            it.bidFloor = initialFloor
            it.bidFloorCur = USD
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.floor = new AdServerFloor(enabled: true, source: source)
            it.shortCircuit = new ShortCircuit(enabled: false)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig).tap {
            it.cur = [USD]
        }

        and: "Bid response in EUR with ad server deal metadata"
        def dealValue = PBSUtils.getRandomPrice(initialFloor.toInteger() + 1)
        def adServerDeal = AdServerDeal.getDefault().tap {
            it.priorityAdjustedCpm = dealValue
            it.cpm = dealValue
        }
        def adServerBidResponse = getResponseWithAdServerDeal(
                bidRequest.id, adServerImp, adServerDeal).tap {
            it.cur = EUR
        }
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsServiceWithCurrency.sendAuctionRequest(bidRequest)

        then: "Response should contain derived floor converted to request currency"
        def convertedFloor = CurrencyUtil.convertCurrency(dealValue, EUR, USD)
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            !shortCircuited
            derivedFloors == [
                    (adServerImp.id): new DerivedFloor(
                            floor: convertedFloor, currency: USD, bidder: GENERIC)
            ]
        }

        and: "Response should contain debug floor in request currency"
        assert response.ext.debug.adServer.floors == [
                (adServerImp.id): new DebugAdServerFloor(
                        floor: initialFloor,
                        currency: USD,
                        deal: new AdServerDealDebug(
                                bidder: GENERIC,
                                dealId: adServerBidResponse.seatbid.first().bid.first().dealid,
                                value: convertedFloor))
        ]

        cleanup: "Remove PBS container"
        pbsServiceFactory.removeContainer(config)

        where:
        source << [PRIORITY_ADJUSTED_CPM, CPM]
    }

    def "PBS should short-circuit auction when deal priority doesn't exceed max priority"() {
        given: "Bid request with short-circuit enabled in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def maxPriority = PBSUtils.getRandomNumber(1, 12)
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with ad server deal metadata"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority + dealPriorityOffset)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should indicate short-circuited auction"
        assert response.ext.prebid.adServer.shortCircuited == true

        and: "Response shouldn't contain skipped bidders in debug"
        assert !response.ext.debug.adServer.skipped

        and: "Response should retain ad server bid"
        assert response.seatbid.bid.impid.flatten() == [adServerImp.id]

        where:
        dealPriorityOffset << [-1, 0]
    }

    def "PBS shouldn't short-circuit auction when short-circuit is #shortCircuit and priority offset is #dealPriorityOffset"() {
        given: "Bid request with short-circuit config in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def maxPriority = PBSUtils.getRandomNumber(2, 11)
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: shortCircuit, maxPriority: maxPriority)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with ad server deal metadata"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority + dealPriorityOffset)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response shouldn't indicate short-circuited auction"
        assert response.ext.prebid.adServer.shortCircuited == false

        and: "Response shouldn't contain skipped bidders in debug"
        assert !response.ext.debug.adServer.skipped

        and: "Response should retain ad server bid"
        assert response.seatbid.bid.impid.flatten() == [adServerImp.id]

        where:
        shortCircuit | dealPriorityOffset
        true         | 1
        false        | -1
    }

    def "PBS should short-circuit auction and skip non-priority bidder in pre-auction mode"() {
        given: "Bid request with short-circuit enabled in pre-auction mode"
        def maxPriority = PBSUtils.getRandomNumber(1, 12)
        def adServerImp = Imp.getDefaultImpression().tap {
            it.ext.prebid.bidder.openx = Openx.getDefaultOpenx()
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with qualifying deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response without deal metadata for non-priority bidder"
        openXBidder.setResponse(encode(BidResponse.getDefaultBidResponse(bidRequest)))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == true
        }

        and: "Response should contain only priority bidder bid"
        verifyAll(response.seatbid) {
            it.seat == [GENERIC]
            it.bid.impid.flatten() == [adServerImp.id]
        }

        and: "Response should contain skipped non-priority bidder in debug"
        assert response.ext.debug.adServer.skipped == [OPENX]

        and: "PBS shouldn't call non-priority bidder"
        assert !openXBidder.getBidderRequests(bidRequest.id)
    }

    def "PBS should short-circuit auction and discard non-priority bidder bid in parallel mode"() {
        given: "Bid request with short-circuit enabled in parallel mode"
        def maxPriority = PBSUtils.getRandomNumber(1, 12)
        def adServerImp = Imp.getDefaultImpression().tap {
            it.ext.prebid.bidder.openx = Openx.getDefaultOpenx()
        }
        def adServerConfig = RequestPrebidAdServer.getDefault(PARALLEL, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with qualifying deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response without deal metadata for non-priority bidder"
        openXBidder.setResponse(encode(BidResponse.getDefaultBidResponse(bidRequest)))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PARALLEL
            shortCircuited == true
        }

        and: "Response should contain only priority bidder bid"
        verifyAll(response.seatbid) {
            seat == [GENERIC]
            bid.impid.flatten() == [adServerImp.id]
        }

        and: "Response should contain skipped non-priority bidder in debug"
        assert response.ext.debug.adServer.skipped == [OPENX]

        and: "PBS should call non-priority bidder"
        assert openXBidder.getBidderRequest(bidRequest.id)
    }

    def "PBS shouldn't short-circuit auction when not every imp has qualifying deal"() {
        given: "Bid request with short-circuit enabled in pre-auction mode"
        def maxPriority = PBSUtils.getRandomNumber(1, 12)
        def adServerImp = Imp.getDefaultImpression()
        def openXImp = getOpenXImp()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp, openXImp], adServerConfig)

        and: "Bid response with qualifying deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        and: "Bid response without deal metadata for non-priority bidder"
        openXBidder.setResponse(encode(BidResponse.getDefaultBidResponse(bidRequest)))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response shouldn't indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
        }

        and: "Response should contain both bidder bids"
        assert response.seatbid.seat.sort() == [GENERIC, OPENX].sort()

        and: "Response shouldn't contain skipped bidders in debug"
        assert !response.ext.debug.adServer.skipped

        and: "PBS should call non-priority bidder"
        assert openXBidder.getBidderRequest(bidRequest.id)
    }

    def "PBS shouldn't short-circuit auction for #type deal when max priority is null"() {
        given: "Bid request with short-circuit enabled without max priority in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: null)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with non-sponsorship deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(type, 1).tap {
            it.cpm = PBSUtils.getRandomPrice()
        }
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response shouldn't indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
        }

        and: "Response shouldn't contain stripped metadata or skipped bidders in debug"
        verifyAll(response.ext.debug.adServer) {
            !stripped
            !skipped
        }

        and: "Response should retain ad server bid"
        assert response.seatbid.bid.impid.flatten() == [adServerImp.id]

        where:
        type << [UNKNOWN, RESERVATION, NON_RESERVATION, HOUSE]
    }

    def "PBS should short-circuit auction when max priority is 12 and deal priority is invalid"() {
        given: "Bid request with short-circuit max priority 12 in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: 12)
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with missing or default-tier priority for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, dealPriority)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == true
        }

        and: "Response shouldn't contain stripped metadata or skipped bidders in debug"
        verifyAll(response.ext.debug.adServer) {
            !stripped
            !skipped
        }

        and: "Response should retain ad server bid"
        assert response.seatbid.bid.impid.flatten() == [adServerImp.id]

        where:
        dealPriority << [null, 0, PBSUtils.getRandomNumber(12)]
    }

    def "PBS shouldn't short-circuit auction when positive priority offset raises effective priority above max priority"() {
        given: "Bid request with positive priority offset in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def maxPriority = PBSUtils.getRandomNumber(1, 10)
        def offset = PBSUtils.getRandomNumber(1, 10)
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
            it.priorityOffsets = [(GENERIC): offset]
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with ad server deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response shouldn't indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == false
        }

        and: "Response shouldn't contain stripped metadata or skipped bidders in debug"
        verifyAll(response.ext.debug.adServer) {
            !stripped
            !skipped
        }

        and: "Response should retain ad server bid"
        assert response.seatbid.bid.impid.flatten() == [adServerImp.id]

        and: "PBS shouldn't forward ad server config to bidder"
        assert !bidder.getBidderRequest(bidRequest.id).ext?.prebid?.adServer
    }

    def "PBS should short-circuit auction when negative priority offset lowers effective priority to max priority"() {
        given: "Bid request with negative priority offset in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def maxPriority = PBSUtils.getRandomNumber(2, 10)
        def priorityOffsetsValue = PBSUtils.getRandomNegativeNumber(1, maxPriority - 1)
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
            it.priorityOffsets = [(GENERIC): priorityOffsetsValue]
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with ad server deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority + priorityOffsetsValue)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == true
        }

        and: "Response shouldn't contain stripped metadata or skipped bidders in debug"
        verifyAll(response.ext.debug.adServer) {
            !stripped
            !skipped
        }

        and: "Response should retain ad server bid with original priority"
        verifyAll(response.seatbid.first.bid.first) {
            impid == adServerImp.id
            ext.prebid.deal.priority == adServerDeal.priority
        }
    }

    def "PBS should short-circuit auction when negative priority offset produces negative effective priority"() {
        given: "Bid request with negative priority offset in pre-auction mode"
        def adServerImp = Imp.getDefaultImpression()
        def maxPriority = PBSUtils.getRandomNumber(1, 10)
        def offset = PBSUtils.getRandomNumber(maxPriority + 2)
        def adServerConfig = RequestPrebidAdServer.getDefault(PRE_AUCTION, [GENERIC]).tap {
            it.shortCircuit = new ShortCircuit(enabled: true, maxPriority: maxPriority)
            it.priorityOffsets = [(GENERIC): -offset]
        }
        def bidRequest = getBidRequestWithAdServer([adServerImp], adServerConfig)

        and: "Bid response with ad server deal metadata for priority bidder"
        def adServerDeal = AdServerDeal.getDefault(UNKNOWN, maxPriority + 1)
        def adServerBidResponse = getResponseWithAdServerDeal(bidRequest.id, adServerImp, adServerDeal)
        bidder.setResponse(encode(adServerBidResponse))

        when: "PBS processes auction request"
        def response = pbsService.sendAuctionRequest(bidRequest)

        then: "Response should indicate short-circuited auction"
        verifyAll(response.ext.prebid.adServer) {
            mode == PRE_AUCTION
            shortCircuited == true
        }

        and: "Response shouldn't contain stripped metadata or skipped bidders in debug"
        verifyAll(response.ext.debug.adServer) {
            !stripped
            !skipped
        }

        and: "Response should retain ad server bid"
        assert response.seatbid.bid.impid.flatten() == [adServerImp.id]
    }

    private static Map<String, DebugAdServerFloor> getDebugFloors(BidRequest request,
                                                                  BidResponse bidResponse) {
        def source = request.ext.prebid.adServer.floor?.source
        def allowedBidders = request.ext.prebid.adServer.allowPriorityBidders

        bidResponse.seatbid
                .findAll { allowedBidders?.contains(it.seat) }
                .collectEntries { seatBid ->
                    seatBid.bid
                            .findAll { it.dealid && it.ext?.prebid?.deal }
                            .collectEntries { bid ->
                                def imp = request.imp.find { it.id == bid.impid }
                                def deal = bid.ext.prebid.deal
                                def value = source == CPM || deal.priorityAdjustedCpm == null ? deal.cpm : deal.priorityAdjustedCpm

                                [(bid.impid): new DebugAdServerFloor(
                                        floor: imp.bidFloor,
                                        currency: imp.bidFloorCur ?: USD,
                                        deal: new AdServerDealDebug(
                                                bidder: seatBid.seat,
                                                dealId: bid.dealid,
                                                value: value))]
                            }
                }
    }

    private static Imp getOpenXImp() {
        Imp.getDefaultImpression().tap {
            it.bidFloor = PBSUtils.getRandomPrice()
            it.ext.prebid.bidder.generic = null
            it.ext.prebid.bidder.openx = Openx.getDefaultOpenx()
        }
    }

    private static BidRequest getBidRequestWithAdServer(List<Imp> imps,
                                                        RequestPrebidAdServer adServerConfig) {

        BidRequest.getDefaultBidRequest().tap {
            it.imp = imps
            it.tmax = DEFAULT_TMAX
            it.ext.prebid.adServer = adServerConfig
        }
    }

    private static BidResponse getResponseWithAdServerDeal(String requestId,
                                                           Imp imp,
                                                           AdServerDeal deal = AdServerDeal.default) {
        getResponseWithAdServerDeal(requestId, [imp], deal)
    }

    private static BidResponse getResponseWithAdServerDeal(String requestId,
                                                           List<Imp> imps,
                                                           AdServerDeal deal = AdServerDeal.default) {

        def bidResponse = new BidResponse(id: requestId)
        def bids = Bid.getDefaultBids(imps)
        bids.forEach {
            it.dealid = PBSUtils.randomString
            it.ext = new BidExt(prebid: new Prebid(deal: deal))
        }
        def seatBid = new SeatBid(bid: bids, seat: imps.first.getBidderName())
        bidResponse.seatbid = [seatBid]
        bidResponse
    }
}
