package com.campuspolio.domain.project.entity;

/**
 * 파일 업로드 용도 (업로드 시 검증 규칙 선택용)
 * - THUMBNAIL, CONTENT_IMAGE: png/jpg, 최대 100MB (정책)
 * - REVIEW_SOURCE: AI 리뷰 전용 코드 파일, 파일당 1MB, 프로젝트당 20개 (FE 제안 D-01)
 *
 * DB에는 저장하지 않으며, 저장된 파일은 확장자로 구분한다.
 */
public enum ProjectFilePurpose {
    THUMBNAIL,
    CONTENT_IMAGE,
    REVIEW_SOURCE;

    public boolean isImage() {
        return this == THUMBNAIL || this == CONTENT_IMAGE;
    }
}
