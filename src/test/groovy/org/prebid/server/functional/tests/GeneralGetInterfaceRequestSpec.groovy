package org.prebid.server.functional.tests

import org.prebid.server.functional.model.db.StoredRequest
import org.prebid.server.functional.model.db.StoredResponse
import org.prebid.server.functional.model.request.auction.BidRequest
import org.prebid.server.functional.model.request.auction.Content
import org.prebid.server.functional.model.request.auction.Device
import org.prebid.server.functional.model.request.auction.DeviceExt
import org.prebid.server.functional.model.request.auction.DeviceType
import org.prebid.server.functional.model.request.auction.PrebidStoredRequest
import org.prebid.server.functional.model.request.auction.PublicCountryIp
import org.prebid.server.functional.model.request.auction.StoredAuctionResponse
import org.prebid.server.functional.model.request.get.GetAuctionRequest
import org.prebid.server.functional.model.response.auction.SeatBid
import org.prebid.server.functional.service.PrebidServerException
import org.prebid.server.functional.util.PBSUtils

import static io.netty.handler.codec.http.HttpResponseStatus.BAD_REQUEST
import static org.prebid.server.functional.model.request.auction.DebugCondition.DISABLED
import static org.prebid.server.functional.model.request.auction.DebugCondition.ENABLED
import static org.prebid.server.functional.model.request.auction.DistributionChannel.APP
import static org.prebid.server.functional.model.request.auction.DistributionChannel.DOOH
import static org.prebid.server.functional.model.request.auction.DistributionChannel.SITE
import static org.prebid.server.functional.model.response.auction.ErrorType.PREBID

class GeneralGetInterfaceRequestSpec extends BaseSpec {

    def "PBS should process bid request from default general get request"() {
        given: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "PBS should perform bidder request"
        assert bidder.getBidderRequest(request.id)

        where:
        generalGetRequest << [
                new GetAuctionRequest(storedRequestId: PBSUtils.randomString),
                new GetAuctionRequest(storedRequestIdLegacy: PBSUtils.randomString)
        ]
    }

    def "PBS should prioritise new storedRequest param over legacy when both present"() {
        given: "General get request with new and old stored request param"
        def generalGetRequest = new GetAuctionRequest(storedRequestId: PBSUtils.randomString,
                storedRequestIdLegacy: PBSUtils.randomString)

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.storedRequestId, request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "PBS should perform bidder request"
        assert bidder.getBidderRequest(request.id)
    }

    def "PBS should respond with error when process bid request is not specified in general get request"() {
        given: "General get request without stored request param"
        def generalGetRequest = new GetAuctionRequest()

        when: "PBS processes general get request"
        defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Request should fail with an error"
        def exception = thrown(PrebidServerException)
        assert exception.statusCode == BAD_REQUEST.code()
        assert exception.responseBody == "Invalid request format: Request require the stored request id."
    }

    def "PBS should apply accountId from general get request when it's specified"() {
        given: "Default stored request"
        def request = BidRequest.getDefaultBidRequest(distributionType).tap {
            setAccountId(null)
            ext.prebid.storedRequest = new PrebidStoredRequest(id: generalGetRequest.storedRequestId)
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain accountId from param"
        assert bidder.getBidderRequest(request.id).accountId == generalGetRequest.resolveAccountId()

        where:
        generalGetRequest                                                            | distributionType
        GetAuctionRequest.default.tap { it.accountId = PBSUtils.randomNumber }       | SITE
        GetAuctionRequest.default.tap { it.accountId = PBSUtils.randomNumber }       | APP
        GetAuctionRequest.default.tap { it.accountId = PBSUtils.randomNumber }       | DOOH
        GetAuctionRequest.default.tap { it.accountIdLegacy = PBSUtils.randomNumber } | SITE
        GetAuctionRequest.default.tap { it.accountIdLegacy = PBSUtils.randomNumber } | APP
        GetAuctionRequest.default.tap { it.accountIdLegacy = PBSUtils.randomNumber } | DOOH
    }

    def "PBS should prioritise new accountId param over legacy when both present"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.accountId = PBSUtils.randomNumber
            it.accountIdLegacy = PBSUtils.randomNumber
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            setAccountId(generalGetRequest.accountId)
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain accountId from param"
        assert bidder.getBidderRequest(request.id).accountId == generalGetRequest.accountId
    }

    def "PBS should apply tmax from general get request when it's specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.timeoutMax = PBSUtils.getRandomNumber(3000, 5000)
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain tmax from param"
        assert PBSUtils.isApproximatelyEqual(bidder.getBidderRequest(request.id).tmax.toInteger(), generalGetRequest.timeoutMax)
    }

    def "PBS shouldn't apply tmax from general get request when it's set to 0"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.timeoutMax = 0
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain tmax from stored request"
        assert PBSUtils.isApproximatelyEqual(bidder.getBidderRequest(request.id).tmax.toInteger(), request.tmax.toInteger())
    }

    def "PBS should use tmax from stored request when timeoutMax from general get request is negative"() {
        given: "General get request with negative timeoutMax"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.timeoutMax = PBSUtils.randomNegativeNumber
        }

        and: "Stored request with tmax"
        def tmax = PBSUtils.getRandomNumber(1000, 5000)
        def request = BidRequest.getDefaultBidRequest().tap {
            it.tmax = tmax
        }

        and: "Save stored request into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors or warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should preserve tmax from stored request"
        assert PBSUtils.isApproximatelyEqual(bidder.getBidderRequest(request.id).tmax.toInteger(), tmax)
    }

    def "PBS should apply debug from general get request when it's specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.debug = debugCondition
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            it.test = null
            it.ext.prebid.debug = null
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain debug from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.ext.prebid.debug == debugCondition

        and: "Bidder request should not update test parameter"
        assert !bidderRequest.test

        where:
        debugCondition << [DISABLED, ENABLED]
    }

    def "PBS should apply test from general GET request when specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.test = testCondition
            it.debug = null
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            it.test = null
            it.ext.prebid.debug = null
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain test from parameter"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.test == testCondition

        and: "Bidder request should disable debug parameter"
        assert bidderRequest.ext?.prebid?.debug == DISABLED

        where:
        testCondition << [DISABLED, ENABLED]
    }

    def "PBS should apply outputformat from general get request when it's specified"() {
        given: "Default General get request"
        def outputFormat = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.outputFormat = outputFormat
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain outputformat from param"
        assert bidder.getBidderRequest(request.id).ext.prebid.outputFormat == outputFormat
    }

    def "PBS should apply outputmodule from general get request when it's specified"() {
        given: "Default General get request"
        def outputModule = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.outputModule = outputModule
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain outputModule from param"
        assert bidder.getBidderRequest(request.id).ext.prebid.outputModule == outputModule
    }

    def "PBS should apply storedAuctionResponse from general get request when it's specified"() {
        given: "Default General get request"
        def storedAuctionResponseId = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.storedAuctionResponseId = storedAuctionResponseId
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.storedRequestId, request)
        storedRequestDao.save(storedRequest)

        and: "Stored response in DB"
        def storedAuctionResponse = SeatBid.getStoredResponse(request)
        def storedResponse = new StoredResponse(responseId: storedAuctionResponseId,
                storedAuctionResponse: storedAuctionResponse)
        storedResponseDao.save(storedResponse)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should contain same stored auction response as requested"
        assert response.seatbid == [storedAuctionResponse]

        and: "PBS should emit warning"
        assert response.ext?.warnings[PREBID]*.code == [999]
        assert response.ext?.warnings[PREBID]*.message == ['no auction. response defined by storedauctionresponse']

        and: "Response should not contain errors"
        assert !response.ext?.errors

        and: "PBS shouldn't send request to bidder"
        assert !bidder.getRequestCount(request.id)
    }

    def "PBS should apply dnt from general get request when it's specified"() {
        given: "Default General get request"
        def dnt = PBSUtils.randomNumber
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.doNotTrack = dnt
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain dnt from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.device.dnt == dnt
    }

    def "PBS should apply lmt from general get request when it's specified"() {
        given: "Default General get request"
        def lmt = PBSUtils.randomNumber
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.limitAdTracking = lmt
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain lmt from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.device.lmt == lmt
    }

    def "PBS should apply bcat from general get request when it's specified"() {
        given: "Default General get request"
        def bcat = [PBSUtils.randomString]
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.blockedCategories = bcat
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain bcat from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.bcat == bcat
    }

    def "PBS should apply badv from general get request when it's specified"() {
        given: "Default General get request"
        def badv = [PBSUtils.randomString]
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.blockedAdvertisers = badv
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain badv from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.badv == badv
    }

    def "PBS should apply page from general get request when it's specified"() {
        given: "Default General get request"
        def page = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.page = page
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain page from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.site.page == page
    }

    def "PBS should apply app bundle from general get request when specified"() {
        given: "Default General get request"
        def bundle = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.appBundle = bundle
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest(APP)

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain app bundle from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.app.bundle == bundle
    }

    def "PBS should apply app name from general get request when specified"() {
        given: "Default General get request"
        def name = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.appName = name
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest(APP)

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain app name from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.app.name == name
    }

    def "PBS should apply app store URL from general get request when specified"() {
        given: "Default General get request"
        def storeUrl = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.storeUrl = storeUrl
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest(APP)

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain app storeUrl from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.app.storeUrl == storeUrl
    }

    def "PBS should apply distribution data from general get request when it's specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.contentGenre = PBSUtils.randomString
            it.contentLanguage = PBSUtils.randomString
            it.contentRating = PBSUtils.randomString
            it.contentCategory = PBSUtils.randomNumber
            it.contentCategoryTaxonomy = PBSUtils.randomNumber
            it.contentTitle = PBSUtils.randomString
            it.contentUrl = PBSUtils.randomString
            it.contentLivestream = PBSUtils.randomNumber
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest(distributionType)

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain content fields from params"
        verifyAll(getRequestContent(bidder.getBidderRequest(request.id))) {
            it.genre == generalGetRequest.contentGenre
            it.language == generalGetRequest.contentLanguage
            it.contentrating == generalGetRequest.contentRating
            it.cat == [generalGetRequest.contentCategory.toString()]
            it.cattax == generalGetRequest.contentCategoryTaxonomy
            it.title == generalGetRequest.contentTitle
            it.url == generalGetRequest.contentUrl
            it.livestream == generalGetRequest.contentLivestream
        }

        where:
        distributionType << [SITE, APP, DOOH]
    }

    def "PBS should apply series from general get request when it's specified"() {
        given: "Default General get request"
        def contentSeries = PBSUtils.randomString
        def generalGetRequest = (rawGeneralGetRequest(contentSeries) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest(distributionType)

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain contentSeries from param"
        assert getRequestContent(bidder.getBidderRequest(request.id)).series == contentSeries

        where:
        distributionType | rawGeneralGetRequest
        SITE             | { String series -> new GetAuctionRequest(contentSeries: series) }
        APP              | { String series -> new GetAuctionRequest(contentSeries: series) }
        DOOH             | { String series -> new GetAuctionRequest(contentSeries: series) }

        SITE             | { String series -> new GetAuctionRequest(contentSeriesAlias: series) }
        APP              | { String series -> new GetAuctionRequest(contentSeriesAlias: series) }
        DOOH             | { String series -> new GetAuctionRequest(contentSeriesAlias: series) }

        SITE             | { String series -> new GetAuctionRequest(contentSeries: series, contentSeriesAlias: PBSUtils.randomString) }
        APP              | { String series -> new GetAuctionRequest(contentSeries: series, contentSeriesAlias: PBSUtils.randomString) }
        DOOH             | { String series -> new GetAuctionRequest(contentSeries: series, contentSeriesAlias: PBSUtils.randomString) }
    }

    def "PBS should apply device ip info from general get request when it's specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.deviceIp = deviceIp
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain device ip from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert getDeviceIp(bidderRequest.device) == deviceIp

        where:
        deviceIp << [
                PBSUtils.getRandomEnum(PublicCountryIp).v4,
                PBSUtils.getRandomEnum(PublicCountryIp).maskedIPv6
        ]
    }

    def "PBS should apply device params from general get request when it's specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.deviceUa = PBSUtils.randomString
            it.deviceType = PBSUtils.getRandomEnum(DeviceType)
            it.deviceIfa = PBSUtils.randomString
            it.deviceIfaType = PBSUtils.randomString
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain device info from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        verifyAll(bidderRequest.device) {
            it.ua == generalGetRequest.deviceUa
            it.devicetype == generalGetRequest.deviceType
            it.ifa == generalGetRequest.deviceIfa
            it.ext.ifaType == generalGetRequest.deviceIfaType
        }
    }

    def "PBS should populate site.page from referer header when page is not specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.getDefault()

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            site.page = null
            site.publisher.domain = PBSUtils.randomString
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def page = "http://${PBSUtils.randomString}"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest, ['Referer': page])

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain site page from header"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.site.page == page
    }

    def "PBS should apply user agent info from #header header of get request when parameter is not specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.getDefault()

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def ua = PBSUtils.randomString
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest, ['User-Agent': '', (header): ua]) // remove original user-agent

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain device ua from header"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.device.ua == ua

        where:
        header << ["User-Agent", "X-Device-User-Agent"]
    }

    def "PBS should apply device ip info from #header header of get request when parameter is not specified"() {
        given: "Default General get request"
        def generalGetRequest = GetAuctionRequest.getDefault()

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest, [(header): deviceIp])

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain device IP from header"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert getDeviceIp(bidderRequest.device) == deviceIp

        where:
        header            | deviceIp
        "X-Forwarded-For" | PBSUtils.getRandomEnum(PublicCountryIp).v4
        "X-Forwarded-For" | PBSUtils.getRandomEnum(PublicCountryIp).maskedIPv6

        "X-Device-IP"     | PBSUtils.getRandomEnum(PublicCountryIp).v4
        "X-Device-IP"     | PBSUtils.getRandomEnum(PublicCountryIp).maskedIPv6

        "X-Real-IP"       | PBSUtils.getRandomEnum(PublicCountryIp).v4
        "X-Real-IP"       | PBSUtils.getRandomEnum(PublicCountryIp).maskedIPv6

        "True-Client-IP"  | PBSUtils.getRandomEnum(PublicCountryIp).v4
        "True-Client-IP"  | PBSUtils.getRandomEnum(PublicCountryIp).maskedIPv6
    }

    def "PBS should use original values from stored request when it's not specified in get request"() {
        given: "Default General get request"
        def storedRequestId = PBSUtils.randomString
        def generalGetRequest = new GetAuctionRequest(storedRequestId: storedRequestId)

        and: "Default stored request"
        def bidRequestDevice = new Device().tap {
            it.dnt = PBSUtils.randomNumber
            it.lmt = PBSUtils.randomNumber
            it.ip = PBSUtils.getRandomEnum(PublicCountryIp).v4
            it.ipv6 = PBSUtils.getRandomEnum(PublicCountryIp).maskedIPv6
            it.ua = PBSUtils.randomString
            it.devicetype = PBSUtils.getRandomEnum(DeviceType)
            it.ifa = PBSUtils.randomString
            it.ext = new DeviceExt(ifaType: PBSUtils.randomString)
        }

        def request = BidRequest.getDefaultBidRequest().tap {
            it.tmax = PBSUtils.getRandomNumber(1000, 5000)
            it.bcat = [PBSUtils.randomString]
            it.badv = [PBSUtils.randomString]
            it.device = bidRequestDevice

            it.ext.prebid.outputFormat = PBSUtils.randomString
            it.ext.prebid.outputModule = PBSUtils.randomString
            it.ext.prebid.storedAuctionResponse = new StoredAuctionResponse(id: PBSUtils.randomNumber)
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(storedRequestId, request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should preserve original values from stored request"
        verifyAll(bidder.getBidderRequest(request.id)) {
            it.bcat == request.bcat
            it.badv == request.badv
            it.device == bidRequestDevice

            it.ext.prebid.outputFormat == request.ext.prebid.outputFormat
            it.ext.prebid.outputModule == request.ext.prebid.outputModule
            it.ext.prebid.storedAuctionResponse == request.ext.prebid.storedAuctionResponse
        }
    }

    def "PBS should use default debug value when it's not specified in get request"() {
        given: "Default General get request"
        def storedRequestId = PBSUtils.randomString
        def generalGetRequest = new GetAuctionRequest(storedRequestId: storedRequestId)

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            it.ext.prebid.debug = requestDebug
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(storedRequestId, request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain disabled debug mode"
        assert bidder.getBidderRequest(request.id).ext.prebid.debug == DISABLED

        where:
        requestDebug << [DISABLED, ENABLED]
    }

    def "PBS should use original content values from stored #channel request when it's not specified in get request"() {
        given: "Default General get request"
        def storedRequestId = PBSUtils.randomString
        def generalGetRequest = new GetAuctionRequest(storedRequestId: storedRequestId)

        and: "Default stored request"
        def content = Content.getDefaultContent().tap {
            it.genre = PBSUtils.randomString
            it.language = PBSUtils.randomString
            it.contentrating = PBSUtils.randomString
            it.cat = [PBSUtils.randomString]
            it.cattax = PBSUtils.randomNumber
            it.series = PBSUtils.randomString
            it.title = PBSUtils.randomString
            it.url = PBSUtils.randomString
            it.livestream = PBSUtils.randomNumber
        }
        def request = BidRequest.getDefaultBidRequest(channel).tap {
            it.getProperty(channel.value).content = content
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(storedRequestId, request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = defaultPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain original content"
        assert getRequestContent(bidder.getBidderRequest(request.id)) == content

        where:
        channel << [SITE, APP, DOOH]
    }

    static String getDeviceIp(Device device) {
        device.ip ?: device.ipv6
    }

    static Content getRequestContent(BidRequest bidderRequest) {
        def distributionChannels = bidderRequest.getRequestDistributionChannels()

        if (distributionChannels.contains(SITE)) {
            return bidderRequest.site.content
        }
        if (distributionChannels.contains(APP)) {
            return bidderRequest.app.content
        }
        return bidderRequest.dooh.content
    }
}
