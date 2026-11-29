package com.campuspolio.domain.project.controller;

import com.campuspolio.domain.project.dto.request.ProjectCreateRequest;
import com.campuspolio.domain.project.dto.request.ProjectPublishRequest;
import com.campuspolio.domain.project.dto.response.ProjectCreateResponse;
import com.campuspolio.domain.project.service.ProjectService;
import com.campuspolio.global.response.ApiResponse;
import com.campuspolio.global.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import com.campuspolio.domain.project.dto.request.ProjectUpdateRequest;
import com.campuspolio.domain.project.dto.response.ProjectUpdateResponse;

@Tag(name = "Project", description = "프로젝트 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projectService;

    @Operation(
            summary = "프로젝트 Draft 생성",
            description = """
                    프로젝트를 Draft 상태로 생성합니다.
                    로그인한 사용자만 가능합니다.
                    생성한 사용자는 OWNER 권한을 가집니다.
                    
                    """
    )
    @PostMapping
    public ApiResponse<ProjectCreateResponse> createProject(
            @Valid @RequestBody ProjectCreateRequest request,
            @AuthenticatedUser Long loginUserId
    ) {

        ProjectCreateResponse response =
                projectService.createProject(
                        loginUserId,
                        request
                );

        return ApiResponse.success(response);
    }

    @Operation(
            summary = "프로젝트 발행",
            description = """
                    편집기의 현재 내용을 저장하고 발행(PUBLISHED + 공개) 상태로 변경합니다.
                    - OWNER만 가능 (아니면 403 PROJECT_FORBIDDEN)
                    - 대학 인증 사용자만 가능 (아니면 403 PROJECT_PUBLISH_FORBIDDEN)
                    - 전체 저장: title, description, content, thumbnail, tags를 모두 보냄 (tags 없으면 [])
                    - 발행 조건: 썸네일 필수(PROJECT_THUMBNAIL_REQUIRED),
                      본문 30자 이상(PROJECT_CONTENT_TOO_SHORT, 앞뒤 공백 제외),
                      최대 50,000자(PROJECT_CONTENT_TOO_LONG)
                    """
    )
    @PostMapping("/{projectId}/publish")
    public ApiResponse<Void> publishProject(
            @PathVariable Long projectId,
            @Valid @RequestBody ProjectPublishRequest request,
            @AuthenticatedUser Long loginUserId
    ) {

        projectService.publishProject(
                loginUserId,
                projectId,
                request
        );

        return ApiResponse.success(null);
    }
    @Operation(
            summary = "프로젝트 수정",
            description = """
                프로젝트를 수정합니다. (Draft 저장)
                - OWNER만 가능 (아니면 403 PROJECT_FORBIDDEN)
                - 전체 저장: 편집기의 현재 상태 전체를 보냄. 보내지 않은 선택 필드는 비운 것으로 저장
                - title 필수(1~255자), tags 필수(없으면 [], 최대 10개, 태그당 10자)
                - 본문 최대 50,000자(PROJECT_CONTENT_TOO_LONG)
                """
    )
    @PatchMapping("/{projectId}")
    public ApiResponse<ProjectUpdateResponse> updateProject(

            @PathVariable
            Long projectId,

            @Valid
            @RequestBody
            ProjectUpdateRequest request,

            @AuthenticatedUser
            Long loginUserId
    ) {

        ProjectUpdateResponse response =
                projectService.updateProject(
                        loginUserId,
                        projectId,
                        request
                );

        return ApiResponse.success(
                response
        );
    }



}