package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;

/**
 * 파일 내용을 AWS S3 버킷에 저장해요 (orbit.storage.s3.bucket 이 있을 때만 켜져요).
 * 저장 위치(storage_key)를 그대로 S3 키로 써서, DB 에 적힌 값은 바꾸지 않아도 돼요.
 * <p>
 * 접속 정보: .env 의 AWS_ACCESS_KEY_ID·AWS_SECRET_ACCESS_KEY (둘 다 있을 때), 없으면 EC2 에 붙인 IAM 역할 등 AWS 기본 방식.
 * 필요한 권한: s3:PutObject·GetObject·DeleteObject·AbortMultipartUpload (버킷 안 파일), s3:ListBucket (버킷).
 * ListBucket 이 없으면 없는 파일을 물었을 때 404 대신 403 이 와서 "없음"을 구분하지 못해요.
 */
@Component
@ConditionalOnExpression("!'${orbit.storage.s3.bucket:}'.isBlank()")
public class S3BlobStore implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(S3BlobStore.class);

    /** 큰 파일은 이 크기씩 나눠 올려요 (S3 는 마지막 조각 말고는 5MB 이상이어야 해요) */
    static final int PART = 8 * 1024 * 1024;

    private final S3Client s3;
    private final String bucket;
    private final int partSize;

    @Autowired
    public S3BlobStore(@Value("${orbit.storage.s3.bucket}") String bucket,
                       @Value("${orbit.storage.s3.region:ap-northeast-2}") String region,
                       @Value("${orbit.storage.s3.access-key:}") String accessKey,
                       @Value("${orbit.storage.s3.secret-key:}") String secretKey) {
        this(client(region, accessKey, secretKey), bucket.trim(), PART);
        log.info("업로드 파일을 S3 버킷 {} ({}) 에 저장해요", this.bucket, region);
    }

    /**
     * 액세스 키가 둘 다 있으면 그 키로(.env 로 켜는 팀원 PC·서버), 없으면 AWS 기본 방식(EC2 IAM 역할, ~/.aws/credentials)으로 접속해요.
     * AWS SDK 는 .env 를 읽지 못해서, .env 의 키는 이렇게 직접 넘겨요
     */
    private static S3Client client(String region, String accessKey, String secretKey) {
        var builder = S3Client.builder().region(Region.of(region));
        if (!accessKey.isBlank() && !secretKey.isBlank()) {
            builder.credentialsProvider(
                    StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey.trim(), secretKey.trim())));
        } else if (!accessKey.isBlank() || !secretKey.isBlank()) {
            throw new IllegalStateException("AWS_ACCESS_KEY_ID 와 AWS_SECRET_ACCESS_KEY 는 둘 다 넣어야 해요");
        }
        return builder.build();
    }

    /** 테스트용 */
    S3BlobStore(S3Client s3, String bucket, int partSize) {
        this.s3 = s3;
        this.bucket = bucket;
        this.partSize = partSize;
    }

    /** 내용을 올리고 크기를 돌려줘요. 크기를 모르는 스트림이라 작은 파일은 한 번에, 큰 파일은 나눠 올려요 */
    public long save(String key, InputStream in) throws IOException {
        byte[] first = in.readNBytes(partSize);
        if (first.length < partSize) {
            s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).build(), RequestBody.fromBytes(first));
            return first.length;
        }
        String uploadId = s3.createMultipartUpload(
                CreateMultipartUploadRequest.builder().bucket(bucket).key(key).build()).uploadId();
        try {
            List<CompletedPart> parts = new ArrayList<>();
            long size = 0;
            byte[] buf = first;
            int no = 1;
            while (buf.length > 0) {
                String etag = s3.uploadPart(UploadPartRequest.builder().bucket(bucket).key(key)
                                .uploadId(uploadId).partNumber(no).contentLength((long) buf.length).build(),
                        RequestBody.fromBytes(buf)).eTag();
                parts.add(CompletedPart.builder().partNumber(no).eTag(etag).build());
                size += buf.length;
                no++;
                if (buf.length < partSize) {
                    break;
                }
                buf = in.readNBytes(partSize);
            }
            s3.completeMultipartUpload(CompleteMultipartUploadRequest.builder().bucket(bucket).key(key)
                    .uploadId(uploadId).multipartUpload(CompletedMultipartUpload.builder().parts(parts).build())
                    .build());
            return size;
        } catch (IOException | RuntimeException e) {
            try {
                s3.abortMultipartUpload(AbortMultipartUploadRequest.builder().bucket(bucket).key(key)
                        .uploadId(uploadId).build());
            } catch (RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    /** S3 에 있으면 읽을 수 있는 Resource, 없으면 비어 있어요 */
    public Optional<Resource> open(String key) {
        return head(key).map(h -> new S3Resource(s3, bucket, key, h.contentLength()));
    }

    /** S3 에 있는지 */
    public boolean exists(String key) {
        return head(key).isPresent();
    }

    public void delete(String key) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
    }

    private Optional<HeadObjectResponse> head(String key) {
        try {
            return Optional.of(s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build()));
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public void destroy() {
        s3.close();
    }
}
