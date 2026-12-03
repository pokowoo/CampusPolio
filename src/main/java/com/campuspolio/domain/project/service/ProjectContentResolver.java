
package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFile;
import com.campuspolio.domain.project.repository.ProjectFileRepository;
import com.campuspolio.domain.project.validator.ProjectFileValidator;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class ProjectContentResolver {

    private static final Pattern MARKDOWN_IMAGE_PATTERN =
            Pattern.compile("(!\\[[^\\]]*\\]\\()([^\\s)]+)(\\))");

    private final S3Uploader s3Uploader;
    private final ProjectFileRepository projectFileRepository;
    private final ProjectFileValidator projectFileValidator;

    /**
     * 요청 본문에 포함된 S3 이미지 URL을 S3 Key로 변환한다.
     * DB에는 Presigned URL이 아닌 S3 Key를 저장한다.
     */
    public String toStoredContent(Project project, String content) {

        if (content == null || content.isBlank()) {
            return content;
        }

        Matcher matcher = MARKDOWN_IMAGE_PATTERN.matcher(content);
        StringBuffer result = new StringBuffer();

        while (matcher.find()) {
            String imageUrl = matcher.group(2);
            String storedValue = toStoredImageKey(project, imageUrl);

            matcher.appendReplacement(
                    result,
                    Matcher.quoteReplacement(
                            matcher.group(1)
                                    + storedValue
                                    + matcher.group(3)
                    )
            );
        }

        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * DB에 저장된 S3 Key를 새 Presigned URL로 변환한다.
     */
    public String toDisplayContent(Project project, String content) {

        if (content == null || content.isBlank()) {
            return content;
        }

        Matcher matcher = MARKDOWN_IMAGE_PATTERN.matcher(content);
        StringBuffer result = new StringBuffer();

        while (matcher.find()) {
            String imageKey = matcher.group(2);
            String displayValue = toDisplayImageUrl(project, imageKey);

            matcher.appendReplacement(
                    result,
                    Matcher.quoteReplacement(
                            matcher.group(1)
                                    + displayValue
                                    + matcher.group(3)
                    )
            );
        }

        matcher.appendTail(result);
        return result.toString();
    }

    private String toStoredImageKey(Project project, String imageUrl) {

        String key = extractImageKey(imageUrl);

        // 외부 이미지 URL 또는 일반 경로는 그대로 유지
        if (key == null || !key.startsWith(S3Uploader.PROJECT_KEY_ROOT)) {
            return imageUrl;
        }

        validateProjectImage(project, key);

        // Markdown 내부에 안전하게 저장하기 위해 경로 인코딩
        // encodePath는 괄호를 남기므로 직접 인코딩한다.
        // (남기면 "image (1).png"가 ![](...image%20(1).png)로 저장돼 첫 ')'에서 이미지 경로가 잘린다)
        return UriUtils.encodePath(key, StandardCharsets.UTF_8)
                .replace("(", "%28")
                .replace(")", "%29");
    }

    private String toDisplayImageUrl(Project project, String imageValue) {

        String key = extractImageKey(imageValue);

        if (key == null || !key.startsWith(S3Uploader.PROJECT_KEY_ROOT)) {
            return imageValue;
        }

        // 다른 프로젝트의 이미지에는 Presigned URL을 발급하지 않는다.
        if (!key.startsWith(S3Uploader.projectKeyPrefix(project.getId()))) {
            return imageValue;
        }

        ProjectFile file = projectFileRepository
                .findByProjectAndS3KeyAndDeletedAtIsNull(project, key)
                .orElse(null);

        if (file == null || !projectFileValidator.isImage(file)) {
            return imageValue;
        }

        return s3Uploader.getPresignedUrl(key);
    }

    private String extractImageKey(String imageValue) {

        if (imageValue == null || imageValue.isBlank()) {
            return null;
        }

        String value = imageValue.strip();

        if (value.startsWith("http://") || value.startsWith("https://")) {
            return s3Uploader.extractKey(value);
        }

        try {
            return UriUtils.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void validateProjectImage(Project project, String key) {

        if (!key.startsWith(S3Uploader.projectKeyPrefix(project.getId()))) {
            throw new CustomException(ErrorCode.PROJECT_CONTENT_IMAGE_INVALID);
        }

        ProjectFile file = projectFileRepository
                .findByProjectAndS3KeyAndDeletedAtIsNull(project, key)
                .orElseThrow(() ->
                        new CustomException(ErrorCode.PROJECT_CONTENT_IMAGE_INVALID)
                );

        if (!projectFileValidator.isImage(file)) {
            throw new CustomException(ErrorCode.PROJECT_CONTENT_IMAGE_INVALID);
        }
    }
}
