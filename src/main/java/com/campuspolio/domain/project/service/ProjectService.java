
package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.dto.request.ProjectCreateRequest;
import com.campuspolio.domain.project.dto.request.ProjectPublishRequest;
import com.campuspolio.domain.project.dto.request.ProjectUpdateRequest;
import com.campuspolio.domain.project.dto.response.MyProjectResponse;
import com.campuspolio.domain.project.dto.response.ProjectCreateResponse;
import com.campuspolio.domain.project.dto.response.ProjectUpdateResponse;
import com.campuspolio.domain.project.entity.*;
import com.campuspolio.domain.project.repository.*;
import com.campuspolio.domain.project.validator.ProjectPublishValidator;
import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final UserProjectRepository userProjectRepository;
    private final TagRepository tagRepository;
    private final ProjectTagRepository projectTagRepository;
    private final ProjectPublishValidator projectPublishValidator;
    private final ProjectThumbnailResolver projectThumbnailResolver;
    private final ProjectContentResolver projectContentResolver;

    /**
     * Draft 생성
     */
    public ProjectCreateResponse createProject(
            Long userId,
            ProjectCreateRequest request
    ) {

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new CustomException(
                                ErrorCode.USER_NOT_FOUND
                        ));

        Project project = Project.createDraft(
                request.title(),
                request.description()
        );

        projectRepository.save(project);

        UserProject owner =
                UserProject.owner(
                        user,
                        project
                );

        userProjectRepository.save(owner);

        return new ProjectCreateResponse(
                project.getId()
        );
    }

    /**
     * 내 프로젝트 조회
     */
    @Transactional(readOnly = true)
    public List<MyProjectResponse> getMyProjects(
            Long userId
    ) {

        List<UserProject> userProjects =
                userProjectRepository.findAllByUser_Id(
                        userId
                );

        List<MyProjectResponse> result =
                new ArrayList<>();

        for (UserProject userProject : userProjects) {

            Project project =
                    userProject.getProject();

            if (project.isDeleted()) {
                continue;
            }

            result.add(
                    new MyProjectResponse(
                            project.getId(),
                            project.getTitle(),
                            projectThumbnailResolver.toUrl(project),
                            project.getStatus(),
                            userProject.getRole(),
                            project.getUpdatedAt()
                    )
            );
        }

        return result;
    }

    /**
     * 프로젝트 발행
     */
    public void publishProject(
            Long userId,
            Long projectId,
            ProjectPublishRequest request
    ) {

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new CustomException(
                                ErrorCode.USER_NOT_FOUND
                        ));

        Project project =
                projectRepository
                        .findByIdAndDeletedAtIsNull(
                                projectId
                        )
                        .orElseThrow(() ->
                                new CustomException(
                                        ErrorCode.PROJECT_NOT_FOUND
                                ));

        UserProject userProject =
                userProjectRepository
                        .findByUserAndProject(
                                user,
                                project
                        )
                        .orElseThrow(() ->
                                new CustomException(
                                        ErrorCode.PROJECT_FORBIDDEN
                                ));

        if (!userProject.isOwner()) {
            throw new CustomException(
                    ErrorCode.PROJECT_FORBIDDEN
            );
        }

        if (!user.isUniversityVerified()) {
            throw new CustomException(
                    ErrorCode.PROJECT_PUBLISH_FORBIDDEN
            );
        }

        // 정책: 제목 + 썸네일 + 본문 30~50,000자
        projectPublishValidator.validatePublishable(
                request.title(),
                request.thumbnail(),
                request.content()
        );

        project.update(
                request.title(),
                request.description(),

                // 본문 이미지 URL → S3 Key 변환
                projectContentResolver.toStoredContent(
                        project,
                        request.content()
                ),

                // 썸네일 URL → S3 Key 변환
                projectThumbnailResolver.toStoredKey(
                        project,
                        request.thumbnail()
                )
        );

        saveTags(
                project,
                request.tags()
        );

        project.publish();
    }

    /**
     * 프로젝트 수정
     */
    public ProjectUpdateResponse updateProject(
            Long userId,
            Long projectId,
            ProjectUpdateRequest request
    ) {

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new CustomException(
                                ErrorCode.USER_NOT_FOUND
                        ));

        Project project =
                projectRepository
                        .findByIdAndDeletedAtIsNull(
                                projectId
                        )
                        .orElseThrow(() ->
                                new CustomException(
                                        ErrorCode.PROJECT_NOT_FOUND
                                ));

        UserProject userProject =
                userProjectRepository
                        .findByUserAndProject(
                                user,
                                project
                        )
                        .orElseThrow(() ->
                                new CustomException(
                                        ErrorCode.PROJECT_FORBIDDEN
                                ));

        if (!userProject.isOwner()) {
            throw new CustomException(
                    ErrorCode.PROJECT_FORBIDDEN
            );
        }

        projectPublishValidator.validateContentLength(
                request.content()
        );

        // Draft 저장에서만 삭제한 이미지가 남아 있어도 허용 (본문은 그대로, 썸네일은 비움)
        // 발행된 프로젝트 수정은 발행과 같이 400
        boolean isDraft = project.getStatus() == ProjectStatus.DRAFT;

        project.update(
                request.title(),
                request.description(),

                // 본문 이미지 URL → S3 Key 변환
                projectContentResolver.toStoredContent(
                        project,
                        request.content(),
                        isDraft
                ),

                // 썸네일 URL → S3 Key 변환
                projectThumbnailResolver.toStoredKey(
                        project,
                        request.thumbnail(),
                        isDraft
                )
        );

        saveTags(
                project,
                request.tags()
        );

        return new ProjectUpdateResponse(
                project.getId()
        );
    }

    /**
     * 태그 저장
     */
    private void saveTags(
            Project project,
            List<String> tagNames
    ) {

        projectTagRepository.deleteAllByProject(
                project
        );

        // 삭제를 먼저 DB에 반영한다.
        // Hibernate는 insert를 delete보다 먼저 실행하므로, flush하지 않으면
        // 같은 태그를 다시 저장할 때 uq_project_tag 중복으로 500이 난다.
        projectTagRepository.flush();

        if (tagNames == null) {
            return;
        }

        // 정책: 태그 unique (같은 요청 안의 중복 태그는 하나로 병합)
        for (String tagName : new LinkedHashSet<>(tagNames)) {

            Tag tag =
                    tagRepository
                            .findByTagName(
                                    tagName
                            )
                            .orElseGet(() ->
                                    tagRepository.save(
                                            Tag.create(
                                                    tagName
                                            )
                                    )
                            );

            projectTagRepository.save(
                    ProjectTag.create(
                            tag,
                            project
                    )
            );
        }
    }
}
