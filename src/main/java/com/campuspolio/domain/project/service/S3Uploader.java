
package com.campuspolio.domain.project.service;

import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
@Slf4j
@Component
@RequiredArgsConstructor
public class S3Uploader {

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;

    // 프로젝트 파일 S3 key 형식: projects/{projectId}/{uuid}-{원본파일명}
    public static final String PROJECT_KEY_ROOT = "projects/";

    @Value("${cloud.aws.s3.bucket}")
    private String bucket;

    public static String projectKeyPrefix(Long projectId) {
        return PROJECT_KEY_ROOT + projectId + "/";
    }

    /**
     * S3 key 또는 우리 버킷의 URL(presigned 포함) → S3 key
     * 다른 호스트의 URL이거나 해석할 수 없으면 null
     */
    public String extractKey(String value) {

        if (value == null) {
            return null;
        }

        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            return value;
        }

        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            String path = uri.getPath();   // URL 디코딩된 경로

            if (host == null || path == null || path.length() < 2
                    || !host.endsWith(".amazonaws.com")) {
                return null;
            }

            path = path.substring(1);

            // virtual-hosted 방식: {bucket}.s3.{region}.amazonaws.com/{key}
            if (host.startsWith(bucket + ".s3")) {
                return path;
            }

            // path 방식: s3.{region}.amazonaws.com/{bucket}/{key}
            if (host.startsWith("s3.") && path.startsWith(bucket + "/")) {
                return path.substring(bucket.length() + 1);
            }

            return null;

        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // 파일 업로드
    public String upload(Long projectId, MultipartFile file) {
        try {
            String originalFilename = file.getOriginalFilename();

            String key = projectKeyPrefix(projectId)
                    + UUID.randomUUID()
                    + "-"
                    + originalFilename;

            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType(file.getContentType())
                    .build();

            s3Client.putObject(
                    request,
                    RequestBody.fromInputStream(
                            file.getInputStream(),
                            file.getSize()
                    )
            );

            return key;

        } catch (S3Exception e) {
            System.err.println("========== S3 ERROR ==========");
            System.err.println("Status Code: " + e.statusCode());
            System.err.println("AWS Error Code: " + e.awsErrorDetails().errorCode());
            System.err.println("AWS Error Message: " + e.awsErrorDetails().errorMessage());
            System.err.println("Request ID: " + e.requestId());
            System.err.println("==============================");

            throw new CustomException(ErrorCode.S3_UPLOAD_FAILED);

        } catch (IOException e) {
            throw new CustomException(ErrorCode.S3_UPLOAD_FAILED);
        }
    }
    // 다운로드용 Presigned URL 생성

    public String getPresignedUrl(String key) {

        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .build();

        GetObjectPresignRequest presignRequest =
                GetObjectPresignRequest.builder()
                        // Presigned URL 만료 시간: 5분
                        .signatureDuration(Duration.ofMinutes(5))
                        .getObjectRequest(getObjectRequest)
                        .build();

        PresignedGetObjectRequest presignedRequest =
                s3Presigner.presignGetObject(presignRequest);

        // URL 생성 결과 검증
        if (!presignedRequest.isBrowserExecutable()) {
            throw new IllegalStateException(
                    "S3 Presigned URL을 브라우저에서 실행할 수 없습니다."
            );
        }

        String presignedUrl = presignedRequest.url().toString();

        // 민감한 서명 정보는 로그에 출력하지 않음
        log.info("S3 Presigned URL 생성 완료. key={}, expiration={}",
                key,
                presignedRequest.expiration());

        return presignedUrl;
    }


    // S3 파일 삭제
    public void delete(String key) {

        DeleteObjectRequest request = DeleteObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .build();

        s3Client.deleteObject(request);
    }
}
