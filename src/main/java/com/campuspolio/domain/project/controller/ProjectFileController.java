package com.campuspolio.domain.project.controller;

import com.campuspolio.domain.project.dto.response.ProjectFileResponse;
import com.campuspolio.domain.project.dto.response.ProjectFileUploadResponse;
import com.campuspolio.domain.project.entity.ProjectFilePurpose;
import io.swagger.v3.oas.annotations.Parameter;
import com.campuspolio.domain.project.service.ProjectFileService;
import com.campuspolio.global.response.ApiResponse;
import com.campuspolio.global.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects")
@Tag(name = "Project File", description = "프로젝트 파일 API")
public class ProjectFileController {

    private final ProjectFileService projectFileService;

    @Operation(summary = "프로젝트 파일 업로드", description = "OWNER만 가능합니다.")
    @PostMapping(
            value = "/{projectId}/files",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ApiResponse<ProjectFileUploadResponse> uploadFile(

            @PathVariable
            Long projectId,

            @RequestPart("file")
            MultipartFile file,

            @Parameter(description = """
                    파일 용도 (기본값 CONTENT_IMAGE)
                    - THUMBNAIL, CONTENT_IMAGE: png/jpg, 최대 100MB
                    - REVIEW_SOURCE: AI 리뷰용 코드 파일, 파일당 1MB, 프로젝트당 20개
                    """)
            @RequestParam(defaultValue = "CONTENT_IMAGE")
            ProjectFilePurpose purpose,

            @AuthenticatedUser
            Long loginUserId
    ) {

        return ApiResponse.success(
                projectFileService.uploadFile(
                        loginUserId,
                        projectId,
                        file,
                        purpose
                )
        );
    }

    @Operation(
            summary = "프로젝트 파일 조회",
            description = """
                    공개 프로젝트는 비로그인도 조회할 수 있습니다.
                    DRAFT·비공개 프로젝트는 OWNER·MEMBER만 조회할 수 있고, 그 외에는 404입니다.
                    리뷰 전용 코드 파일(REVIEW_SOURCE)은 OWNER·MEMBER에게만 포함됩니다.
                    파일 URL은 5분 후 만료됩니다.
                    """
    )
    @GetMapping("/{projectId}/files")
    public ApiResponse<List<ProjectFileResponse>> getFiles(

            @PathVariable
            Long projectId,

            // 공개 프로젝트는 비로그인도 조회 가능 (비로그인이면 null)
            @AuthenticatedUser(required = false)
            Long loginUserId
    ) {

        return ApiResponse.success(
                projectFileService.getFiles(
                        projectId,
                        loginUserId
                )
        );
    }

    @Operation(summary = "프로젝트 파일 삭제", description = "OWNER만 가능합니다.")
    @DeleteMapping("/files/{fileId}")
    public ApiResponse<Void> deleteFile(

            @PathVariable
            Long fileId,

            @AuthenticatedUser
            Long loginUserId
    ) {

        projectFileService.deleteFile(
                loginUserId,
                fileId
        );

        return ApiResponse.success(
                null
        );
    }
}