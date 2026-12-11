package org.prebid.server.functional.service

import io.floci.testcontainers.FlociContainer
import org.prebid.server.functional.model.config.AccountConfig
import org.prebid.server.functional.model.db.StoredImp
import org.prebid.server.functional.model.db.StoredRequest
import org.prebid.server.functional.model.db.StoredResponse
import org.prebid.server.functional.util.ObjectMapperWrapper
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.CreateBucketRequest
import software.amazon.awssdk.services.s3.model.DeleteBucketRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectResponse

final class S3Service implements ObjectMapperWrapper {

    private final S3Client s3PbsService
    private final FlociContainer flociContainer

    static final def DEFAULT_ACCOUNT_DIR = 'account'
    static final def DEFAULT_IMPS_DIR = 'stored-impressions'
    static final def DEFAULT_REQUEST_DIR = 'stored-requests'
    static final def DEFAULT_RESPONSE_DIR = 'stored-responses'

    S3Service(FlociContainer flociContainer) {
        this.flociContainer = flociContainer
        s3PbsService = S3Client.builder()
                .endpointOverride(URI.create(flociContainer.getEndpoint()))
                .credentialsProvider(
                        StaticCredentialsProvider.create(
                                AwsBasicCredentials.create(
                                        flociContainer.getAccessKey(),
                                        flociContainer.getSecretKey())))
                .region(Region.of(flociContainer.getRegion()))
                .build()
    }

    String getAccessKeyId() {
        flociContainer.accessKey
    }

    String getSecretKeyId() {
        flociContainer.secretKey
    }

    String getEndpoint() {
        "http://${flociContainer.getNetworkAliases().get(0)}:${flociContainer.getExposedPorts().get(0)}"
    }

    String getRegion() {
        flociContainer.region
    }

    void createBucket(String bucketName) {
        CreateBucketRequest createBucketRequest = CreateBucketRequest.builder()
                .bucket(bucketName)
                .build()
        s3PbsService.createBucket(createBucketRequest)
    }

    void deleteBucket(String bucketName) {
        DeleteBucketRequest deleteBucketRequest = DeleteBucketRequest.builder()
                .bucket(bucketName)
                .build()
        s3PbsService.deleteBucket(deleteBucketRequest)
    }

    void purgeBucketFiles(String bucketName) {
        s3PbsService.listObjectsV2(ListObjectsV2Request.builder().bucket(bucketName).build()).contents().each { files ->
            s3PbsService.deleteObject(DeleteObjectRequest.builder().bucket(bucketName).key(files.key()).build())
        }
    }

    PutObjectResponse uploadAccount(String bucketName, AccountConfig account, String fileName = account.id) {
        uploadFile(bucketName, encode(account), "${DEFAULT_ACCOUNT_DIR}/${fileName}.json")
    }

    PutObjectResponse uploadStoredRequest(String bucketName, StoredRequest storedRequest, String fileName = storedRequest.requestId) {
        uploadFile(bucketName, encode(storedRequest.requestData), "${DEFAULT_REQUEST_DIR}/${fileName}.json")
    }

    PutObjectResponse uploadStoredResponse(String bucketName, StoredResponse storedRequest, String fileName = storedRequest.responseId) {
        uploadFile(bucketName, encode(storedRequest.storedAuctionResponse), "${DEFAULT_RESPONSE_DIR}/${fileName}.json")
    }

    PutObjectResponse uploadStoredImp(String bucketName, StoredImp storedImp, String fileName = storedImp.impId) {
        uploadFile(bucketName, encode(storedImp.impData), "${DEFAULT_IMPS_DIR}/${fileName}.json")
    }

    PutObjectResponse uploadFile(String bucketName, String fileBody, String path) {
        PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(path)
                .build()
        s3PbsService.putObject(putObjectRequest, RequestBody.fromString(fileBody))
    }
}
