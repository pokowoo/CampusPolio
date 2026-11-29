package com.campuspolio.domain.project.validator;

import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectStatus;
import com.campuspolio.domain.project.entity.UserProject;
import com.campuspolio.domain.project.repository.UserProjectRepository;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ProjectPermissionValidator {

    private final UserProjectRepository userProjectRepository;

    /**
     * 발행 + 공개 프로젝트인지 여부 (비로그인 포함 누구나 열람 가능)
     */
    public boolean isPubliclyVisible(Project project) {
        return project.getStatus() == ProjectStatus.PUBLISHED
                && project.isPublic();
    }

    /**
     * 로그인 사용자가 OWNER 또는 MEMBER인지 여부 (비로그인이면 false)
     */
    public boolean isParticipant(Project project, Long loginUserId) {
        return loginUserId != null
                && userProjectRepository
                .findByUser_IdAndProject_Id(loginUserId, project.getId())
                .isPresent();
    }

    /**
     * 열람 권한 검증
     * - 발행 + 공개: 누구나
     * - DRAFT 또는 비공개: OWNER, MEMBER만
     * - 그 외: 존재 자체를 숨기기 위해 404
     */
    public void validateReadable(Project project, Long loginUserId) {

        if (isPubliclyVisible(project)) {
            return;
        }

        if (isParticipant(project, loginUserId)) {
            return;
        }

        throw new CustomException(ErrorCode.PROJECT_NOT_FOUND);
    }

    /**
     * 참여자(OWNER·MEMBER) 권한 검증 (AI 리뷰)
     * - 비공개 프로젝트의 비참여자: 404 (존재 숨김)
     * - 공개 프로젝트의 비참여자: 403
     */
    public void validateMember(Project project, Long loginUserId) {

        validateReadable(project, loginUserId);

        if (!isParticipant(project, loginUserId)) {
            throw new CustomException(ErrorCode.PROJECT_FORBIDDEN);
        }
    }

    /**
     * OWNER 권한 검증 (수정, 발행, 파일 업로드·삭제)
     * - 참여자가 아니거나 MEMBER면 403
     */
    public void validateOwner(Project project, Long loginUserId) {

        UserProject userProject =
                userProjectRepository
                        .findByUser_IdAndProject_Id(loginUserId, project.getId())
                        .orElseThrow(() ->
                                new CustomException(ErrorCode.PROJECT_FORBIDDEN)
                        );

        if (!userProject.isOwner()) {
            throw new CustomException(ErrorCode.PROJECT_FORBIDDEN);
        }
    }
}
