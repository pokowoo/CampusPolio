package com.campuspolio.domain.project.controller;

import com.campuspolio.domain.project.dto.request.ProjectSearchCondition;
import com.campuspolio.domain.project.dto.response.ProjectDetailResponse;
import com.campuspolio.domain.project.dto.response.ProjectSearchPageResponse;
import com.campuspolio.domain.project.entity.ProjectFilterType;
import com.campuspolio.domain.project.service.ProjectQueryService;
import com.campuspolio.global.response.ApiResponse;
import com.campuspolio.global.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(
        name = "Project Query",
        description = "프로젝트 조회 API"
)
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects")
public class ProjectQueryController {

    private final ProjectQueryService projectQueryService;

    @Operation(
            summary = "프로젝트 검색",
            description = """
                    공개·발행된 프로젝트를 검색합니다.
                    - keyword: 제목 또는 설명에 포함
                    - tags: 선택한 태그를 모두 가진 프로젝트 (AND)
                    - page는 0부터, size는 1~50 (범위 밖이면 400 INVALID_PAGE_REQUEST)
                    """
    )
    @GetMapping
    public ApiResponse<ProjectSearchPageResponse> search(

            @Parameter(description = "검색 키워드")
            @RequestParam(required = false)
            String keyword,

            @Parameter(description = "태그 목록")
            @RequestParam(required = false)
            List<String> tags,

            @Parameter(description = "페이지 번호 (0부터 시작)")
            @RequestParam(defaultValue = "0")
            int page,

            @Parameter(description = "페이지 크기 (기본 9, 1~50)")
            @RequestParam(defaultValue = "9")
            int size,

            @Parameter(description = "정렬 조건 (LATEST: 최신순, VIEW_COUNT: 조회수순)")
            @RequestParam(defaultValue = "LATEST")
            ProjectFilterType filterType,

            // 공개 조회이므로 비로그인도 허용 (로그인 시 isLiked 계산)
            @AuthenticatedUser(required = false)
            Long loginUserId

    ) {

        ProjectSearchCondition condition =
                new ProjectSearchCondition(
                        keyword,
                        tags,
                        page,
                        size,
                        filterType
                );

        return ApiResponse.success(
                projectQueryService.search(
                        loginUserId,
                        condition
                )
        );
    }

    @Operation(
            summary = "프로젝트 상세 조회",
            description = """
                    프로젝트 상세 정보를 조회합니다.
                    - 발행 + 공개 프로젝트는 비로그인도 조회 가능, 조회 시 조회수 증가
                    - DRAFT·비공개 프로젝트는 OWNER·MEMBER만 조회 가능, 그 외 404 (존재 숨김)
                    - 리뷰 전용 코드 파일은 OWNER·MEMBER에게만 files에 포함
                    """
    )
    @GetMapping("/{projectId}")
    public ApiResponse<ProjectDetailResponse> getProjectDetail(

            @Parameter(description = "조회할 프로젝트 ID", example = "1")
            @PathVariable
            Long projectId,

            // 공개 조회이므로 비로그인도 허용 (비로그인이면 null)
            @AuthenticatedUser(required = false)
            Long loginUserId
    ) {

        return ApiResponse.success(
                projectQueryService.getProjectDetail(
                        loginUserId,
                        projectId
                )
        );
    }
}