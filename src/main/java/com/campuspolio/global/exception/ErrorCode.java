
package com.campuspolio.global.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {

    // ======================
    // AUTH
    // ======================

    INVALID_GOOGLE_TOKEN(
            HttpStatus.UNAUTHORIZED,
            "유효하지 않은 Google 토큰입니다."
    ),

    // JWT 인증 오류
    AUTH_REQUIRED(
            HttpStatus.UNAUTHORIZED,
            "로그인이 필요합니다."
    ),

    ACCESS_TOKEN_EXPIRED(
            HttpStatus.UNAUTHORIZED,
            "Access Token이 만료되었습니다."
    ),

    ACCESS_TOKEN_INVALID(
            HttpStatus.UNAUTHORIZED,
            "유효하지 않은 Access Token입니다."
    ),

    GOOGLE_EMAIL_NOT_FOUND(
            HttpStatus.BAD_REQUEST,
            "Google 계정에서 이메일을 가져올 수 없습니다."
    ),

    // AI(Claude) 호출·응답 문제는 외부 의존성 오류이므로 502로 응답한다.
    // 응답이 약속한 JSON 형식이 아닌 것도 AI 쪽 문제라 502로 둔다.
    // 예외: 리뷰용 코드가 AI 입력 한도를 넘은 PROJECT_REVIEW_INPUT_TOO_LARGE는 사용자가 고칠 수 있어 400이다.
    // 프론트는 INPUT_TOO_LARGE(400)와 TRUNCATED(502)를 같은 "파일 수 줄이기" 안내로 처리한다.
    PROJECT_REVIEW_PARSE_ERROR(
            HttpStatus.BAD_GATEWAY,
            "AI 리뷰 결과를 처리하는 중 오류가 발생했습니다."
    ),

    // 연결 실패, 요청 한도 초과(429), Claude 서버 오류(5xx): 다시 시도하면 될 수 있다.
    PROJECT_REVIEW_UPSTREAM_ERROR(
            HttpStatus.BAD_GATEWAY,
            "AI 리뷰 서버와 통신하지 못했습니다. 잠시 후 다시 시도해 주세요."
    ),

    // 429와 입력 초과를 뺀 4xx(API 키, 권한, 요청 형식 등): 다시 시도해도 같은 결과라 운영자가 고쳐야 한다.
    PROJECT_REVIEW_UPSTREAM_REJECTED(
            HttpStatus.BAD_GATEWAY,
            "AI 리뷰 요청을 처리할 수 없습니다. 문제가 계속되면 관리자에게 문의해 주세요."
    ),

    // 리뷰용 코드가 AI가 한 번에 읽을 수 있는 양을 넘었다(Claude 400 "prompt is too long", 413).
    // 사용자가 파일을 줄이면 해결되므로 4xx로 응답한다.
    PROJECT_REVIEW_INPUT_TOO_LARGE(
            HttpStatus.BAD_REQUEST,
            "리뷰할 코드가 AI가 한 번에 읽을 수 있는 양을 넘었습니다. 리뷰용 코드 파일 수를 줄여 다시 시도해 주세요."
    ),

    PROJECT_REVIEW_TRUNCATED(
            HttpStatus.BAD_GATEWAY,
            "리뷰할 코드가 많아 AI 응답이 중간에 잘렸습니다. 리뷰용 코드 파일 수를 줄여 다시 시도해 주세요."
    ),

    PROJECT_REVIEW_REFUSED(
            HttpStatus.BAD_GATEWAY,
            "AI가 이 코드에 대한 리뷰를 거절했습니다."
    ),

    PROJECT_REVIEW_EMPTY_RESPONSE(
            HttpStatus.BAD_GATEWAY,
            "AI 리뷰 응답이 비어 있습니다. 잠시 후 다시 시도해 주세요."
    ),

    S3_UPLOAD_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "S3 업로드에 실패했습니다."
    ),

    PROJECT_REVIEW_FILE_NOT_FOUND(
            HttpStatus.BAD_REQUEST,
            "코드 리뷰 가능한 파일이 없습니다."
    ),

    PROJECT_REVIEW_FILE_LIMIT_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "리뷰용 코드 파일은 프로젝트당 최대 20개까지 첨부할 수 있습니다."
    ),

    INVALID_PAGE_REQUEST(
            HttpStatus.BAD_REQUEST,
            "page는 0 이상, size는 1~50 사이여야 합니다."
    ),

    INVALID_REQUEST(
            HttpStatus.BAD_REQUEST,
            "잘못된 요청입니다."
    ),

    NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "요청한 주소를 찾을 수 없습니다."
    ),

    PROJECT_FILE_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "파일을 찾을 수 없습니다."
    ),

    UNAUTHORIZED(
            HttpStatus.UNAUTHORIZED,
            "로그인이 필요합니다."
    ),

    // ======================
    // USER
    // ======================

    USER_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "사용자를 찾을 수 없습니다."
    ),

    // ======================
    // EMAIL
    // ======================

    EMAIL_NOT_UNIVERSITY_DOMAIN(
            HttpStatus.BAD_REQUEST,
            "대학 이메일(.ac.kr)만 인증할 수 있습니다."
    ),

    EMAIL_VERIFICATION_NOT_FOUND(
            HttpStatus.BAD_REQUEST,
            "인증번호 발송 내역이 없습니다."
    ),

    EMAIL_VERIFICATION_EXPIRED(
            HttpStatus.BAD_REQUEST,
            "인증번호가 만료되었습니다."
    ),

    EMAIL_VERIFICATION_CODE_MISMATCH(
            HttpStatus.BAD_REQUEST,
            "인증번호가 일치하지 않습니다."
    ),

    EMAIL_ALREADY_VERIFIED(
            HttpStatus.BAD_REQUEST,
            "이미 대학 인증이 완료되었습니다."
    ),

    // ======================
    // PROFILE
    // ======================

    PROFILE_ALREADY_EXISTS(
            HttpStatus.CONFLICT,
            "이미 프로필이 존재합니다."
    ),

    PROFILE_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "프로필을 찾을 수 없습니다."
    ),

    // ======================
    // PROJECT
    // ======================

    PROJECT_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "프로젝트를 찾을 수 없습니다."
    ),

    PROJECT_FORBIDDEN(
            HttpStatus.FORBIDDEN,
            "프로젝트 권한이 없습니다."
    ),

    PROJECT_TITLE_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "프로젝트 제목은 필수입니다."
    ),

    PROJECT_CONTENT_TOO_SHORT(
            HttpStatus.BAD_REQUEST,
            "프로젝트 내용은 최소 30자 이상이어야 합니다."
    ),

    PROJECT_CONTENT_TOO_LONG(
            HttpStatus.BAD_REQUEST,
            "프로젝트 내용은 최대 50,000자까지 입력할 수 있습니다."
    ),

    PROJECT_THUMBNAIL_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "프로젝트 썸네일은 필수입니다."
    ),

    PROJECT_THUMBNAIL_INVALID(
            HttpStatus.BAD_REQUEST,
            "썸네일은 이 프로젝트에 업로드한 이미지(png, jpg)여야 합니다."
    ),

    PROJECT_ALREADY_DELETED(
            HttpStatus.BAD_REQUEST,
            "이미 삭제된 프로젝트입니다."
    ),

    PROJECT_NOT_PUBLISHED(
            HttpStatus.BAD_REQUEST,
            "프로젝트 발행 조건을 만족하지 않습니다."
    ),

    // ======================
    // FILE
    // ======================

    INVALID_FILE_TYPE(
            HttpStatus.BAD_REQUEST,
            "허용되지 않는 파일 형식입니다."
    ),

    FILE_SIZE_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "파일 크기 제한을 초과했습니다."
    ),

    PROJECT_PUBLISH_FORBIDDEN(
            HttpStatus.FORBIDDEN,
            "대학 인증 사용자만 프로젝트를 발행할 수 있습니다."
    ),

    // ======================
    // PORTFOLIO
    // ======================

    PORTFOLIO_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "포트폴리오를 찾을 수 없습니다."
    ),

    PORTFOLIO_FORBIDDEN(
            HttpStatus.FORBIDDEN,
            "포트폴리오 권한이 없습니다."
    ),

    PORTFOLIO_TITLE_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "포트폴리오 제목은 필수입니다."
    ),

    PORTFOLIO_ALREADY_DELETED(
            HttpStatus.BAD_REQUEST,
            "이미 삭제된 포트폴리오입니다."
    ),

    UNIVERSITY_VERIFICATION_REQUIRED(
            HttpStatus.FORBIDDEN,
            "대학 인증이 필요합니다."
    ),

    PORTFOLIO_PROJECT_LIMIT_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "포트폴리오에는 최대 50개의 프로젝트만 추가할 수 있습니다."
    ),

    PORTFOLIO_PROJECT_DUPLICATED(
            HttpStatus.BAD_REQUEST,
            "이미 포트폴리오에 추가된 프로젝트입니다."
    ),

    PORTFOLIO_PROJECT_NOT_INCLUDED(
            HttpStatus.BAD_REQUEST,
            "포트폴리오에 포함되지 않은 프로젝트입니다."
    ),

    PORTFOLIO_PUBLIC_PROJECT_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "공개 포트폴리오는 공개 프로젝트를 1개 이상 포함해야 합니다."
    ),

    // ======================
    // COMMON
    // ======================

    PROJECT_NOT_VERIFIED(
            HttpStatus.FORBIDDEN,
            "대학 인증 후 등록 가능합니다."
    ),

    PROJECT_CONTENT_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "프로젝트 내용은 필수입니다."
    ),

    PROJECT_TAG_LIMIT_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "태그는 최대 10개까지 가능합니다."
    ),

    REQUEST_BODY_INVALID(
            HttpStatus.BAD_REQUEST,
            "요청 본문이 올바르지 않습니다. JSON 형식을 확인해주세요."
    ),

    PROJECT_CONTENT_IMAGE_INVALID(
            HttpStatus.BAD_REQUEST,
            "본문 이미지는 이 프로젝트에 업로드한 유효한 이미지여야 합니다."
    ),

    INTERNAL_SERVER_ERROR(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "서버 오류가 발생했습니다."
    );

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }
}
