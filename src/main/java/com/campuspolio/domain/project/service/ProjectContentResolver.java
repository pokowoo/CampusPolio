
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

    /**
     * Markdown 이미지: ![설명](URL), ![설명](URL "캡션"), ![설명](<URL>), ![설명](<URL> "캡션")
     * group(1) = "![설명](", group(2) = URL 또는 <URL>, group(3) = 캡션(있으면) + ")"
     * URL 안의 짝이 맞는 괄호는 허용한다(CommonMark 규칙).
     * 예전에 괄호를 인코딩하지 않고 저장된 "...image%20(1).png"도 끝까지 읽기 위함.
     */
    private static final Pattern MARKDOWN_IMAGE_PATTERN =
            Pattern.compile(
                    "(!\\[[^\\]]*\\]\\()"
                            + "(<[^<>\\n]+>|(?:[^\\s()<>]|\\([^\\s()<>]*\\))+)"
                            + "((?:[ \\t]+(?:\"[^\"\\n]*\"|'[^'\\n]*'))?[ \\t]*\\))"
            );

    private final S3Uploader s3Uploader;
    private final ProjectFileRepository projectFileRepository;
    private final ProjectFileValidator projectFileValidator;

    /**
     * 요청 본문에 포함된 S3 이미지 URL을 S3 Key로 변환한다. (발행·발행된 프로젝트 수정용)
     * DB에는 Presigned URL이 아닌 S3 Key를 저장한다.
     * 이 프로젝트에 업로드한, 삭제되지 않은 이미지만 허용한다.
     */
    public String toStoredContent(Project project, String content) {
        return toStoredContent(project, content, false);
    }

    /**
     * @param allowDeletedImages true면(Draft 저장) 이 프로젝트에 올렸다가 삭제한 이미지가
     *                           본문에 남아 있어도 거부하지 않고 key 그대로 저장한다.
     *                           (파일 삭제 후 저장하지 않고 화면을 닫으면 Draft가 계속 저장 불가가 되는 것을 막는다)
     *                           다른 프로젝트 파일·올린 적 없는 key는 이 경우에도 거부한다.
     */
    public String toStoredContent(Project project, String content, boolean allowDeletedImages) {

        if (content == null || content.isBlank()) {
            return content;
        }

        Matcher matcher = MARKDOWN_IMAGE_PATTERN.matcher(content);
        StringBuffer result = new StringBuffer();

        while (matcher.find()) {
            String storedValue = rewrap(
                    matcher.group(2),
                    toStoredImageKey(project, unwrap(matcher.group(2)), allowDeletedImages)
            );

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
            String displayValue = rewrap(
                    matcher.group(2),
                    toDisplayImageUrl(project, unwrap(matcher.group(2)))
            );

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

    // ![설명](<URL>) 형식의 꺾쇠를 벗긴다
    private static String unwrap(String value) {
        return value.startsWith("<") && value.endsWith(">")
                ? value.substring(1, value.length() - 1)
                : value;
    }

    // 원래 꺾쇠 형식이었으면 다시 감싼다
    private static String rewrap(String original, String value) {
        return original.startsWith("<") ? "<" + value + ">" : value;
    }

    private String toStoredImageKey(Project project, String imageUrl, boolean allowDeletedImages) {

        String key = extractImageKey(imageUrl);

        // 외부 이미지 URL 또는 일반 경로는 그대로 유지
        if (key == null || !key.startsWith(S3Uploader.PROJECT_KEY_ROOT)) {
            return imageUrl;
        }

        // Draft 저장: 이 프로젝트에 올렸다가 삭제한 이미지는 거부하지 않는다
        boolean deletedOwnImage = allowDeletedImages
                && key.startsWith(S3Uploader.projectKeyPrefix(project.getId()))
                && projectFileRepository.existsByProjectAndS3KeyAndDeletedAtIsNotNull(project, key);

        if (!deletedOwnImage) {
            validateProjectImage(project, key);
        }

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
