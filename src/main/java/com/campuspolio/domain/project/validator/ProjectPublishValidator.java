package com.campuspolio.domain.project.validator;

import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import org.springframework.stereotype.Component;

@Component
public class ProjectPublishValidator {

    public static final int MIN_PUBLISH_CONTENT_LENGTH = 30;
    public static final int MAX_CONTENT_LENGTH = 50_000;

    /**
     * 본문 최대 길이 검증 (Draft 저장·발행 공통)
     */
    public void validateContentLength(String content) {

        if (content != null && content.length() > MAX_CONTENT_LENGTH) {
            throw new CustomException(ErrorCode.PROJECT_CONTENT_TOO_LONG);
        }
    }

    /**
     * 정책: PUBLISH 조건 = 제목 + 썸네일 + content 30자 이상 (최대 50,000자)
     * - 본문 길이는 앞뒤 공백을 제외하고 센다.
     */
    public void validatePublishable(
            String title,
            String thumbnail,
            String content
    ) {

        if (title == null || title.isBlank()) {
            throw new CustomException(ErrorCode.PROJECT_TITLE_REQUIRED);
        }

        if (thumbnail == null || thumbnail.isBlank()) {
            throw new CustomException(ErrorCode.PROJECT_THUMBNAIL_REQUIRED);
        }

        validateContentLength(content);

        if (content == null
                || content.strip().length() < MIN_PUBLISH_CONTENT_LENGTH) {
            throw new CustomException(ErrorCode.PROJECT_CONTENT_TOO_SHORT);
        }
    }
}
