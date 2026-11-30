
package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.dto.response.ProjectFileResponse;
import com.campuspolio.domain.project.dto.response.ProjectFileUploadResponse;
import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFile;
import com.campuspolio.domain.project.entity.UserProject;
import com.campuspolio.domain.project.repository.ProjectFileRepository;
import com.campuspolio.domain.project.repository.ProjectRepository;
import com.campuspolio.domain.project.repository.UserProjectRepository;
import com.campuspolio.domain.project.entity.ProjectFilePurpose;
import com.campuspolio.domain.project.validator.ProjectFileValidator;
import com.campuspolio.domain.project.validator.ProjectPermissionValidator;
import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProjectFileService {

    private final ProjectRepository projectRepository;
    private final ProjectFileRepository projectFileRepository;
    private final UserRepository userRepository;
    private final UserProjectRepository userProjectRepository;
    private final S3Uploader s3Uploader;
    private final ProjectPermissionValidator projectPermissionValidator;
    private final ProjectFileValidator projectFileValidator;

    // 파일 업로드
    public ProjectFileUploadResponse uploadFile(
            Long loginUserId,
            Long projectId,
            MultipartFile file,
            ProjectFilePurpose purpose
    ) {

        User user = userRepository.findById(loginUserId)
                .orElseThrow(() ->
                        new CustomException(ErrorCode.USER_NOT_FOUND)
                );

        Project project = projectRepository
                .findByIdAndDeletedAtIsNull(projectId)
                .orElseThrow(() ->
                        new CustomException(ErrorCode.PROJECT_NOT_FOUND)
                );

        UserProject userProject =
                userProjectRepository.findByUserAndProject(user, project)
                        .orElseThrow(() ->
                                new CustomException(ErrorCode.PROJECT_FORBIDDEN)
                        );

        // 정책: 파일 업로드는 OWNER만 가능
        if (!userProject.isOwner()) {
            throw new CustomException(ErrorCode.PROJECT_FORBIDDEN);
        }

        // 정책: 형식·용량·서버측 MIME 검사 (S3 업로드 전에 검증)
        long reviewSourceCount =
                purpose == ProjectFilePurpose.REVIEW_SOURCE
                        ? projectFileRepository
                        .findAllByProjectAndDeletedAtIsNull(project)
                        .stream()
                        .filter(projectFileValidator::isReviewSource)
                        .count()
                        : 0;

        projectFileValidator.validateUpload(file, purpose, reviewSourceCount);

        // S3에 파일 업로드 후 객체 Key 반환
        String s3Key = s3Uploader.upload(projectId, file);

        // DB 저장이 실패해 트랜잭션이 롤백되면 방금 올린 S3 객체를 삭제 (고아 파일 방지)
        deleteFromS3OnRollback(s3Key);

        // 객체 Key를 DB에 저장
        ProjectFile projectFile = ProjectFile.create(
                project,
                file.getOriginalFilename(),
                s3Key,
                file.getContentType(),
                file.getSize()
        );

        projectFileRepository.save(projectFile);

        // 클라이언트에는 Presigned URL 반환
        String fileUrl = s3Uploader.getPresignedUrl(s3Key);

        return new ProjectFileUploadResponse(
                projectFile.getId(),
                fileUrl
        );
    }

    private void deleteFromS3OnRollback(String s3Key) {

        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {

                        if (status == STATUS_COMMITTED) {
                            return;
                        }

                        try {
                            s3Uploader.delete(s3Key);
                            log.warn("업로드 롤백으로 S3 객체 삭제: {}", s3Key);
                        } catch (RuntimeException e) {
                            log.error("업로드 롤백 후 S3 객체 삭제 실패 (수동 정리 필요): {}", s3Key, e);
                        }
                    }
                }
        );
    }

    // 프로젝트 파일 목록 조회
    @Transactional(readOnly = true)
    public List<ProjectFileResponse> getFiles(
            Long projectId,
            Long loginUserId
    ) {

        Project project = projectRepository
                .findByIdAndDeletedAtIsNull(projectId)
                .orElseThrow(() ->
                        new CustomException(ErrorCode.PROJECT_NOT_FOUND)
                );

        // 정책: DRAFT·비공개 프로젝트 파일은 OWNER·MEMBER만, 그 외 404
        projectPermissionValidator.validateReadable(project, loginUserId);

        // 리뷰 전용 코드 파일은 OWNER·MEMBER에게만 노출
        boolean isParticipant =
                projectPermissionValidator.isParticipant(project, loginUserId);

        return projectFileRepository
                .findAllByProjectAndDeletedAtIsNull(project)
                .stream()
                .filter(file -> isParticipant
                        || !projectFileValidator.isReviewSource(file))
                .map(file -> new ProjectFileResponse(
                        file.getId(),
                        file.getOriginalName(),
                        s3Uploader.getPresignedUrl(file.getS3Key()),
                        file.getContentType(),
                        file.getFileSize()
                ))
                .toList();
    }

    // 파일 삭제
    public void deleteFile(
            Long loginUserId,
            Long fileId
    ) {

        ProjectFile file = projectFileRepository
                .findByIdAndDeletedAtIsNull(fileId)
                .orElseThrow(() ->
                        new CustomException(ErrorCode.PROJECT_FILE_NOT_FOUND)
                );

        Project project = file.getProject();

        if (project == null || project.isDeleted()) {
            throw new CustomException(ErrorCode.PROJECT_FILE_NOT_FOUND);
        }

        // 정책: 파일 삭제는 OWNER만 가능 (S3 삭제 전에 검증)
        projectPermissionValidator.validateOwner(project, loginUserId);

        // S3 실제 객체 삭제
        s3Uploader.delete(file.getS3Key());

        // DB Soft Delete
        file.delete();
    }
}
