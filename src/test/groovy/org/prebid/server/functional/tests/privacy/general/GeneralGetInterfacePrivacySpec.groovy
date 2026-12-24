package org.prebid.server.functional.tests.privacy.general

import org.prebid.server.functional.model.config.AccountGdprConfig
import org.prebid.server.functional.model.config.PurposeConfig
import org.prebid.server.functional.model.db.StoredRequest
import org.prebid.server.functional.model.request.GppSectionId
import org.prebid.server.functional.model.request.auction.BidRequest
import org.prebid.server.functional.model.request.auction.ConsentedProvidersSettings
import org.prebid.server.functional.model.request.auction.DebugCondition
import org.prebid.server.functional.model.request.auction.Regs
import org.prebid.server.functional.model.request.auction.RegsExt
import org.prebid.server.functional.model.request.auction.User
import org.prebid.server.functional.model.request.auction.UserExt
import org.prebid.server.functional.model.request.get.GetAuctionRequest
import org.prebid.server.functional.tests.privacy.PrivacyBaseSpec
import org.prebid.server.functional.util.PBSUtils
import org.prebid.server.functional.util.privacy.CcpaConsent
import org.prebid.server.functional.util.privacy.TcfConsent
import org.prebid.server.functional.util.privacy.gpp.v1.UsNatV1Consent

import static org.prebid.server.functional.model.config.Purpose.P2
import static org.prebid.server.functional.model.config.PurposeEnforcement.BASIC
import static org.prebid.server.functional.model.config.PurposeEnforcement.NO
import static org.prebid.server.functional.model.privacy.Metric.TEMPLATE_ADAPTER_DISALLOWED_COUNT
import static org.prebid.server.functional.model.privacy.Metric.TEMPLATE_REQUEST_DISALLOWED_COUNT
import static org.prebid.server.functional.model.request.GppSectionId.HEADER_V1
import static org.prebid.server.functional.model.request.GppSectionId.TCF_EU_V2
import static org.prebid.server.functional.model.request.amp.ConsentType.BOGUS
import static org.prebid.server.functional.model.request.amp.ConsentType.GPP
import static org.prebid.server.functional.model.request.amp.ConsentType.TCF_1
import static org.prebid.server.functional.model.request.amp.ConsentType.TCF_2
import static org.prebid.server.functional.model.request.amp.ConsentType.US_PRIVACY
import static org.prebid.server.functional.model.request.auction.ActivityType.FETCH_BIDS
import static org.prebid.server.functional.model.response.auction.ErrorType.PREBID
import static org.prebid.server.functional.util.privacy.TcfConsent.GENERIC_VENDOR_ID
import static org.prebid.server.functional.util.privacy.TcfConsent.PurposeId.BASIC_ADS

class GeneralGetInterfacePrivacySpec extends PrivacyBaseSpec {

    def "PBS should apply gpp consent from general get request when it's specified"() {
        given: "Default General get request"
        def consentValue = new TcfConsent.Builder()
                .setPurposesLITransparency(BASIC_ADS)
                .setVendorLegitimateInterest([GENERIC_VENDOR_ID])
                .setDisclosedVendors([GENERIC_VENDOR_ID])
                .build()
                .toString()
        def generalGetRequest = (consentGeneralRequest(consentValue) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain user consent info from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.user.consent == consentValue

        where:
        consentGeneralRequest <<
                [
                        { String tcfConsent -> new GetAuctionRequest(tcfConsent: tcfConsent) },
                        { String tcfConsent -> new GetAuctionRequest(tcfConsent: tcfConsent, generalConsent: PBSUtils.randomString) },
                        { String tcfConsent -> new GetAuctionRequest(tcfConsent: tcfConsent, consentString: PBSUtils.randomString) },
                ]
    }

    def "PBS should recognise consent as TCF v1 when consent type is TCF_1"() {
        given: "Default General get request"
        def consentValue = new TcfConsent.Builder()
                .setPurposesLITransparency(BASIC_ADS)
                .setVendorLegitimateInterest([GENERIC_VENDOR_ID])
                .setDisclosedVendors([GENERIC_VENDOR_ID])
                .build()
                .toString()
        def generalGetRequest = (consentGeneralRequest(consentValue) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
            it.consentType = TCF_1
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain user consent info from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.user.consent == consentValue

        and: "Bidder request shouldn't contain regs gpp and regs usPrivacy"
        assert !bidderRequest.regs.gpp
        assert !bidderRequest.regs.usPrivacy

        where:
        consentGeneralRequest <<
                [
                        { String gppConsent -> new GetAuctionRequest(generalConsent: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent, generalConsent: PBSUtils.randomString) }
                ]
    }

    def "PBS should recognise consent as US Privacy when consent type is us_privacy"() {
        given: "Default General get request"
        def generalGetRequest = (consentGeneralRequest(new CcpaConsent().getConsentString()) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
            it.consentType = US_PRIVACY
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain regs.usPrivacy"
        def bidderRequest = bidder.getBidderRequest(request.id)
        verifyAll(bidderRequest) {
            regs.usPrivacy == new CcpaConsent().getConsentString()
            regs.ext == new RegsExt()
        }

        and: "Shouldn't contain other privacy info"
        verifyAll(bidderRequest.regs) {
            !it.coppa
            !it.gpc
            !it.gpp
            !it.gppSid
        }

        and: "Shouldn't contain user consent"
        assert !bidderRequest.user.consent

        where:
        consentGeneralRequest <<
                [
                        { String gppConsent -> new GetAuctionRequest(generalConsent: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent, generalConsent: PBSUtils.randomString) }
                ]
    }

    def "PBS should recognise consent as GPP when consent type is GPP"() {
        given: "Default General get request"
        def consentValue = new UsNatV1Consent.Builder().build().toString()
        def generalGetRequest = (consentGeneralRequest(consentValue) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
            it.consentType = GPP
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain regs.gpp"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.gpp == consentValue

        and: "Shouldn't contain other privacy info"
        verifyAll(bidderRequest.regs) {
            !it.coppa
            !it.gpc
            !it.gppSid
        }

        and: "Bidder request shouldn't contain regs.ext"
        assert bidderRequest.regs.ext == new RegsExt()

        and: "Shouldn't contain user consent"
        assert !bidderRequest.user.consent

        where:
        consentGeneralRequest <<
                [
                        { String gppConsent -> new GetAuctionRequest(generalConsent: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent, generalConsent: PBSUtils.randomString) }
                ]
    }

    def "PBS should return an error when consent type is invalid"() {
        given: "Default General get request"
        def accountId = PBSUtils.randomNumber.toString()
        def generalGetRequest = consentGeneralRequest.tap {
            it.storedRequestId = PBSUtils.randomString
            it.accountId = accountId
            it.consentType = BOGUS
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            setAccountId(accountId)
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should contain error"
        assert response.ext?.errors[PREBID]*.code == [999]
        assert response.ext?.errors[PREBID]*.message == ["Invalid consent_type param passed"]

        where:
        consentGeneralRequest << [
                new GetAuctionRequest(generalConsent: PBSUtils.randomString),
                new GetAuctionRequest(consentString: PBSUtils.randomString),
                new GetAuctionRequest(consentString: PBSUtils.randomString, generalConsent: PBSUtils.randomString)
        ]
    }

    def "PBS should ignore consent params and not populate privacy regs when consentType is missing"() {
        given: "Default General get request"
        def accountId = PBSUtils.randomNumber.toString()
        def generalGetRequest = consentGeneralRequest.tap {
            it.storedRequestId = PBSUtils.randomString
            it.accountId = accountId
            it.consentType = null
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            setAccountId(accountId)
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Shouldn't contain other privacy info"
        def bidderRequest = bidder.getBidderRequest(request.id)
        verifyAll(bidderRequest.regs) {
            !it.coppa
            !it.gdpr
            !it.gpc
            !it.usPrivacy
            !it.gpp
            !it.gppSid
        }

        and: "Bidder request shouldn't contain regs.ext"
        assert bidderRequest.regs.ext == new RegsExt()

        where:
        consentGeneralRequest << [
                new GetAuctionRequest(generalConsent: PBSUtils.randomString),
                new GetAuctionRequest(consentString: PBSUtils.randomString),
                new GetAuctionRequest(consentString: PBSUtils.randomString, generalConsent: PBSUtils.randomString)
        ]
    }

    def "PBS should apply gdpr from general get request when it's specified"() {
        given: "Default General get request"
        def gdprValue = PBSUtils.randomBinary
        def accountId = PBSUtils.randomNumber
        def generalGetRequest = (consentGeneralRequest(gdprValue) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
            it.accountId = accountId
        }

        and: "Default stored request"
        def consentValue = new TcfConsent.Builder().setDisclosedVendors([GENERIC_VENDOR_ID]).build()
        def request = getGdprBidRequest(consentValue).tap {
            setAccountId(accountId as String)
        }

        and: "Save account GDPR configuration into DB"
        def purposes = [(P2): new PurposeConfig(enforcePurpose: NO, enforceVendors: false)]
        def accountGdprConfig = new AccountGdprConfig(purposes: purposes)
        def account = getAccountWithGdpr(accountId as String, accountGdprConfig)
        accountDao.save(account)

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain gdpr from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.gdpr == gdprValue

        where:
        consentGeneralRequest << [
                { Integer gdpr -> new GetAuctionRequest(gdpr: gdpr) },
                { Integer gdpr -> new GetAuctionRequest(gdprApplies: gdpr) },
                { Integer gdpr -> new GetAuctionRequest(gdpr: gdpr, gdprApplies: PBSUtils.randomBoolean) },
        ]
    }

    def "PBS should apply usp from general get request when it's specified"() {
        given: "Default General get request"
        def usp = new CcpaConsent().getConsentString()
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.usPrivacy = usp
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain usPrivacy from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.usPrivacy == usp
    }

    def "PBS should apply addtl_consent from general get request when it's specified"() {
        given: "Default General get request"
        def addtlConsent = PBSUtils.randomString
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.additionalConsent = addtlConsent
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain addtlConsent from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.user.ext.consentedProvidersSettings.consentedProviders == addtlConsent
    }

    def "PBS should apply gpp from general get request when it's specified"() {
        given: "Default General get request"
        def gppConsent = SIMPLE_GPC_DISALLOW_LOGIC.toString()
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.gpp = gppConsent
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain regs.gpp from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.gpp == gppConsent
    }

    def "PBS should apply gpp section ids from general get request when it's specified"() {
        given: "Default General get request"
        def gppSids = [PBSUtils.getRandomEnum(GppSectionId.class, [TCF_EU_V2, HEADER_V1])].intValue
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.gppSid = gppSids
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain gpp_sid from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.gppSid == gppSids
    }

    def "PBS should apply coppa from general get request when it's specified"() {
        given: "Default General get request"
        def coppa = PBSUtils.randomBinary
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.coppa = coppa
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain coppa from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.coppa == coppa
    }

    def "PBS should apply gpc from general get request when it's specified"() {
        given: "Default General get request"
        def gpc = PBSUtils.randomBinary
        def generalGetRequest = GetAuctionRequest.default.tap {
            it.globalPrivacyControl = gpc
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest()

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain gpc from param"
        def bidderRequest = bidder.getBidderRequest(request.id)
        assert bidderRequest.regs.ext.gpc as Integer == gpc
    }

    def "PBS should use original values from stored request when it's not specified in get request"() {
        given: "Default General get request"
        def storedRequestId = PBSUtils.randomString
        def generalGetRequest = new GetAuctionRequest(storedRequestId: storedRequestId)

        and: "Default stored request"
        def userForRequest = User.defaultUser.tap {
            it.consent = new TcfConsent.Builder().setDisclosedVendors([GENERIC_VENDOR_ID]).build().toString()
            it.ext = new UserExt(consentedProvidersSettings: new ConsentedProvidersSettings(consentedProviders: PBSUtils.randomString))
        }
        def regsForRequest = new Regs().tap {
            it.gdpr = 0 // for preventing bidder block
            it.gpp = SIMPLE_GPC_DISALLOW_LOGIC
            it.usPrivacy = new CcpaConsent().getConsentString()
            it.gppSid = [PBSUtils.randomNumber]
            it.ext = new RegsExt(gpc: PBSUtils.randomNumber)
            it.coppa = 0
        }
        def request = BidRequest.getDefaultBidRequest().tap {
            user = userForRequest
            regs = regsForRequest
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Bidder request should contain privacy data from original request"
        verifyAll(bidder.getBidderRequest(request.id)) {
            it.user.consent == userForRequest.consent
            it.user.ext.consentedProvidersSettings == userForRequest.ext.consentedProvidersSettings
            it.regs == regsForRequest
        }
    }

    def "PBS should properly process privacy functionality when it's required"() {
        given: "Default General get request"
        def consentValue = new TcfConsent.Builder().setDisclosedVendors([GENERIC_VENDOR_ID]).build().toString()
        def accountId = PBSUtils.randomNumber.toString()
        def generalGetRequest = (consentGeneralRequest(consentValue) as GetAuctionRequest).tap {
            it.storedRequestId = PBSUtils.randomString
            it.accountId = accountId
            it.debug = DebugCondition.ENABLED
            it.consentType = TCF_2
            it.gdpr = 1
        }

        and: "Default stored request"
        def request = BidRequest.getDefaultBidRequest().tap {
            setAccountId(accountId)
        }

        and: "Save storedRequest into DB"
        def storedRequest = StoredRequest.getStoredRequest(generalGetRequest.resolveStoredRequestId(), request)
        storedRequestDao.save(storedRequest)

        and: "Save account GDPR configuration into DB"
        def purposes = [(P2): new PurposeConfig(enforcePurpose: BASIC, enforceVendors: true)]
        def accountGdprConfig = new AccountGdprConfig(purposes: purposes)
        def account = getAccountWithGdpr(request.accountId, accountGdprConfig)
        accountDao.save(account)

        and: "Flush metrics"
        flushMetrics(privacyPbsService)

        when: "PBS processes general get request"
        def response = privacyPbsService.sendGetAuctionRequest(generalGetRequest)

        then: "Response should not contain errors and warnings"
        assert !response.ext?.errors
        assert !response.ext?.warnings

        and: "Resolved request should contain TCF v2 privacy data"
        def bidderRequest = response.ext.debug.resolvedRequest
        verifyAll(bidderRequest) {
            it.user.consent == consentValue
            it.regs.gdpr == 1
        }

        and: "Shouldn't contain other privacy info"
        verifyAll(bidderRequest.regs) {
            !it.coppa
            !it.gpc
            !it.usPrivacy
            !it.gpp
        }

        and: "Bidder request should contain an empty regs.ext"
        assert bidderRequest.regs.ext == new RegsExt()

        and: "PBS should cancel request"
        assert !bidder.getBidderRequests(request.id)

        and: "General GET request with TCF_2 consent type should update privacy enforcement metrics"
        def metrics = privacyPbsService.sendCollectedMetricsRequest()
        assert metrics[TEMPLATE_ADAPTER_DISALLOWED_COUNT.getValue(request, FETCH_BIDS)] == 1
        assert metrics[TEMPLATE_REQUEST_DISALLOWED_COUNT.getValue(request, FETCH_BIDS)] == 1

        where:
        consentGeneralRequest <<
                [
                        { String gppConsent -> new GetAuctionRequest(tcfConsent: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(generalConsent: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent) },
                        { String gppConsent -> new GetAuctionRequest(tcfConsent: gppConsent, generalConsent: PBSUtils.randomString) },
                        { String gppConsent -> new GetAuctionRequest(tcfConsent: gppConsent, consentString: PBSUtils.randomString) },
                        { String gppConsent -> new GetAuctionRequest(consentString: gppConsent, generalConsent: PBSUtils.randomString) }
                ]
    }
}
