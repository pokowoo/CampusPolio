package com.campuspolio.domain.project.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 프로젝트 수정 요청 (전체 저장)
 * - 편집기의 현재 상태 전체를 보낸다. 보내지 않은(null) 선택 필드는 비운 것으로 저장된다.
 * - tags는 필수이며, 빈 배열이면 태그를 모두 제거한다.
 */
public record ProjectUpdateRequest(

        @NotBlank(message = "제목은 필수입니다.")
        @Size(max = 255, message = "제목은 255자 이하로 입력해주세요.")
        String title,

        @Size(max = 1000, message = "설명은 1000자 이하로 입력해주세요.")
        String description,

        // 최대 50,000자는 서비스에서 PROJECT_CONTENT_TOO_LONG으로 검증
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
