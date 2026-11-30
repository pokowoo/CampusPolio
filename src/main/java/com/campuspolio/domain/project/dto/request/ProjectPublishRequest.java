package com.campuspolio.domain.project.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 프로젝트 발행 요청 (저장 + 발행을 한 번에)
 * - 편집기의 현재 상태 전체를 보낸다. (PATCH 전체 저장과 같은 형태)
 * - 발행 조건(썸네일 필수, 본문 30~50,000자)은 서비스에서 검증한다.
 */
public record ProjectPublishRequest(

        @NotBlank(message = "제목은 필수입니다.")
        @Size(max = 255, message = "제목은 255자 이하로 입력해주세요.")
        String title,

        @Size(max = 1000, message = "설명은 1000자 이하로 입력해주세요.")
        String description,

        String content,

        @Size(max = 4096, message = "썸네일 경로는 4096자 이하로 입력해주세요.")
        String thumbnail,

        @NotNull(message = "태그 목록은 필수입니다. 태그가 없으면 빈 배열을 보내주세요.")
        @Size(max = 10, message = "태그는 최대 10개까지 가능합니다.")
        List<
                @NotBlank(message = "빈 태그는 사용할 수 없습니다.")
                @Size(max = 10, message = "태그는 10자 이하로 입력해주세요.")
                String> tags

) {
}
