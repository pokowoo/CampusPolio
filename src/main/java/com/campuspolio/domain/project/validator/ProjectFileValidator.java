package com.campuspolio.domain.project.validator;

import com.campuspolio.domain.project.entity.ProjectFile;
import com.campuspolio.domain.project.entity.ProjectFilePurpose;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class ProjectFileValidator {

    // 정책: png/jpg, 최대 100MB
    public static final long MAX_IMAGE_SIZE = 100L * 1024 * 1024;

    // FE 제안(D-01): 리뷰 전용 코드 파일, 파일당 1MB, 프로젝트당 20개
    public static final long MAX_REVIEW_SOURCE_SIZE = 1024L * 1024;
    public static final int MAX_REVIEW_SOURCE_COUNT = 20;

    // 확장자 → 허용 content-type
    private static final Map<String, Set<String>> IMAGE_TYPES = Map.of(
            "png", Set.of("image/png"),
            "jpg", Set.of("image/jpeg"),
            "jpeg", Set.of("image/jpeg")
    );

    // AI 리뷰가 읽는 코드 확장자
    private static final Set<String> REVIEW_SOURCE_EXTENSIONS = Set.of(
            "java", "js", "ts", "html", "css", "py", "sql", "xml",
            "json", "yml", "yaml", "properties", "gradle", "md"
    );

    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private static final byte[] JPEG_SIGNATURE = {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF
    };

    private static final int TEXT_CHECK_BYTES = 8 * 1024;

    /**
     * 업로드 파일 검증
     * - 이미지: 확장자 + content-type + 서버측 MIME(파일 시그니처) 검사, 최대 100MB
     * - 리뷰 소스: 코드 확장자 + 텍스트 파일 여부, 최대 1MB, 프로젝트당 20개
     */
    public void validateUpload(
            MultipartFile file,
            ProjectFilePurpose purpose,
            long currentReviewSourceCount
    ) {

        if (file == null || file.isEmpty()) {
            throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
        }

        String extension = extractExtension(file.getOriginalFilename());

        if (purpose.isImage()) {
            validateImage(file, extension);
            return;
        }

        validateReviewSource(file, extension, currentReviewSourceCount);
    }

    /**
     * 저장된 파일이 리뷰 전용 코드 파일인지 (확장자 기준)
     */
    public boolean isReviewSource(ProjectFile file) {
        return REVIEW_SOURCE_EXTENSIONS.contains(
                extractExtension(file.getOriginalName())
        );
    }

    /**
     * 저장된 파일이 이미지(png, jpg)인지 (확장자 기준)
     */
    public boolean isImage(ProjectFile file) {
        return isImageName(file.getOriginalName());
    }

    /**
     * 파일명(또는 S3 key)이 이미지(png, jpg) 확장자인지
     */
    public boolean isImageName(String fileName) {
        return IMAGE_TYPES.containsKey(extractExtension(fileName));
    }

    private void validateImage(MultipartFile file, String extension) {

        Set<String> allowedTypes = IMAGE_TYPES.get(extension);

        if (allowedTypes == null) {
            throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
        }

        String contentType = file.getContentType() == null
                ? ""
                : file.getContentType().toLowerCase(Locale.ROOT);

        if (!allowedTypes.contains(contentType)) {
            throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
        }

        if (file.getSize() > MAX_IMAGE_SIZE) {
            throw new CustomException(ErrorCode.FILE_SIZE_EXCEEDED);
        }

        // 서버측 MIME 검사: 실제 파일 시그니처가 확장자와 일치하는지
        byte[] signature = extension.equals("png") ? PNG_SIGNATURE : JPEG_SIGNATURE;

        if (!startsWith(readHead(file, signature.length), signature)) {
            throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
        }
    }

    private void validateReviewSource(
            MultipartFile file,
            String extension,
            long currentReviewSourceCount
    ) {

        if (!REVIEW_SOURCE_EXTENSIONS.contains(extension)) {
            throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
        }

        if (file.getSize() > MAX_REVIEW_SOURCE_SIZE) {
            throw new CustomException(ErrorCode.FILE_SIZE_EXCEEDED);
        }

        if (currentReviewSourceCount >= MAX_REVIEW_SOURCE_COUNT) {
            throw new CustomException(ErrorCode.PROJECT_REVIEW_FILE_LIMIT_EXCEEDED);
        }

        // 서버측 검사: 바이너리(NUL 바이트 포함) 파일은 코드 파일로 인정하지 않음
        for (byte b : readHead(file, TEXT_CHECK_BYTES)) {
            if (b == 0) {
                throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
            }
        }
    }

    private String extractExtension(String fileName) {

        if (fileName == null) {
            return "";
        }

        int index = fileName.lastIndexOf('.');

        if (index == -1 || index == fileName.length() - 1) {
            return "";
        }

        return fileName.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    private byte[] readHead(MultipartFile file, int length) {

        try (InputStream inputStream = file.getInputStream()) {
            return inputStream.readNBytes(length);
        } catch (IOException e) {
            throw new CustomException(ErrorCode.INVALID_FILE_TYPE);
        }
    }

    private boolean startsWith(byte[] head, byte[] signature) {

        return head.length >= signature.length
                && Arrays.equals(
                Arrays.copyOf(head, signature.length),
                signature
        );
    }
}
