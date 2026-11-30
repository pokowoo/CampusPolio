
package com.campuspolio.domain.project.service;

import com.campuspolio.domain.profile.entity.UserProfile;
import com.campuspolio.domain.profile.repository.UserProfileRepository;
import com.campuspolio.domain.project.dto.request.ProjectSearchCondition;
import com.campuspolio.domain.project.dto.response.*;
import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFilterType;
import com.campuspolio.domain.project.entity.UserProject;
import com.campuspolio.domain.project.repository.*;
import com.campuspolio.domain.project.specification.ProjectSpecification;
import com.campuspolio.domain.project.validator.ProjectFileValidator;
import com.campuspolio.domain.project.validator.ProjectPermissionValidator;
import com.campuspolio.domain.user.entity.User;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProjectQueryServiceImpl
        implements ProjectQueryService {

    private final ProjectRepository projectRepository;
    private final ProjectTagRepository projectTagRepository;
    private final UserProjectRepository userProjectRepository;
    private final UserProfileRepository userProfileRepository;
    private final ProjectLikeRepository projectLikeRepository;
    private final ProjectFileRepository projectFileRepository;
    private final S3Uploader s3Uploader;
    private final ProjectPermissionValidator projectPermissionValidator;
    private final ProjectFileValidator projectFileValidator;
    private final ProjectThumbnailResolver projectThumbnailResolver;
    private final ProjectContentResolver projectContentResolver;

    private static final int MIN_PAGE_SIZE = 1;
    private static final int MAX_PAGE_SIZE = 50;

    @Override
    public ProjectSearchPageResponse search(
            Long loginUserId,
            ProjectSearchCondition condition
    ) {

        // FE 제안(COMMON-02): page 0부터, size 1~50 (범위 밖이면 400)
        if (condition.page() < 0
                || condition.size() < MIN_PAGE_SIZE
                || condition.size() > MAX_PAGE_SIZE) {
            throw new CustomException(ErrorCode.INVALID_PAGE_REQUEST);
        }

        Sort sort;

        if (condition.filterType()
                == ProjectFilterType.VIEW_COUNT) {

            sort = Sort.by(
                    Sort.Direction.DESC,
                    "viewCount"
            );

        } else {

            sort = Sort.by(
                    Sort.Direction.DESC,
                    "createdAt"
            );
        }

        Pageable pageable =
                PageRequest.of(
                        condition.page(),
                        condition.size(),
                        sort
                );

        Specification<Project> spec =
                Specification.allOf(
                        ProjectSpecification.publishedOnly(),
                        ProjectSpecification.keywordContains(
                                condition.keyword()
                        ),
                        ProjectSpecification.hasAllTags(
                                condition.tags()
                        )
                );

        Page<Project> result =
                projectRepository.findAll(
                        spec,
                        pageable
                );

        List<ProjectSearchResponse> content =
                result.getContent()
                        .stream()
                        .map(project -> {

                            List<String> tags =
                                    projectTagRepository
                                            .findAllByProject(project)
                                            .stream()
                                            .map(projectTag ->
                                                    projectTag.getTag().getTagName()
                                            )
                                            .toList();

                            List<ProjectUserResponse> users =
                                    userProjectRepository
                                            .findAllByProject(project)
                                            .stream()
                                            .map(userProject -> {

                                                User user =
                                                        userProject.getUser();

                                                String name =
                                                        userProfileRepository
                                                                .findByUser(user)
                                                                .map(UserProfile::getName)
                                                                .orElse("이름없음");

                                                return new ProjectUserResponse(
                                                        user.getId(),
                                                        name,
                                                        userProject.getRole()
                                                );
                                            })
                                            .toList();

                            long likeCount =
                                    projectLikeRepository
                                            .countByProject_Id(
                                                    project.getId()
                                            );

                            return new ProjectSearchResponse(
                                    project.getId(),
                                    project.getTitle(),
                                    project.getDescription(),
                                    projectThumbnailResolver.toUrl(project),
                                    tags,
                                    users,
                                    project.getViewCount(),
                                    likeCount,
                                    loginUserId != null
                                            && projectLikeRepository
                                            .existsByUser_IdAndProject_Id(
                                                    loginUserId,
                                                    project.getId()
                                            )
                            );
                        })
                        .toList();

        return new ProjectSearchPageResponse(
                content,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Override
    @Transactional
    public ProjectDetailResponse getProjectDetail(
            Long loginUserId,
            Long projectId
    ) {

        Project project =
                projectRepository
                        .findByIdAndDeletedAtIsNull(
                                projectId
                        )
                        .orElseThrow(() ->
                                new CustomException(
                                        ErrorCode.PROJECT_NOT_FOUND
                                )
                        );

        // 정책: DRAFT·비공개 프로젝트는 OWNER·MEMBER만, 그 외 404 (존재 숨김)
        projectPermissionValidator.validateReadable(project, loginUserId);

        boolean isParticipant =
                projectPermissionValidator.isParticipant(project, loginUserId);

        // 정책: 조회수는 발행 + 공개 프로젝트만 증가
        if (projectPermissionValidator.isPubliclyVisible(project)) {
            project.increaseViewCount();
        }

        List<String> tags =
                projectTagRepository
                        .findAllByProject(project)
                        .stream()
                        .map(projectTag ->
                                projectTag.getTag()
                                        .getTagName()
                        )
                        .toList();

        List<ProjectDetailUserResponse> users =
                userProjectRepository
                        .findAllByProject(project)
                        .stream()
                        .map(userProject -> {

                            UserProfile profile =
                                    userProfileRepository
                                            .findByUserId(
                                                    userProject
                                                            .getUser()
                                                            .getId()
                                            )
                                            .orElse(null);

                            return new ProjectDetailUserResponse(
                                    userProject.getUser().getId(),
                                    profile != null
                                            ? profile.getName()
                                            : "알 수 없음",
                                    userProject.getRole()
                            );
                        })
                        .toList();

        List<ProjectDetailFileResponse> files =
                projectFileRepository
                        .findAllByProjectAndDeletedAtIsNull(project)
                        .stream()
                        // 리뷰 전용 코드 파일은 OWNER·MEMBER에게만 노출
                        .filter(file -> isParticipant
                                || !projectFileValidator.isReviewSource(file))
                        .map(file ->
                                new ProjectDetailFileResponse(
                                        file.getId(),
                                        file.getOriginalName(),
                                        s3Uploader.getPresignedUrl(file.getS3Key())
                                )
                        )
                        .toList();

        long likeCount =
                projectLikeRepository
                        .countByProject_Id(
                                projectId
                        );

        boolean isLiked =
                loginUserId != null
                        && projectLikeRepository
                        .existsByUser_IdAndProject_Id(
                                loginUserId,
                                projectId
                        );

        return new ProjectDetailResponse(
                project.getId(),
                project.getTitle(),
                project.getDescription(),

                // DB의 S3 Key → 새로운 Presigned URL 변환
                projectContentResolver.toDisplayContent(
                        project,
                        project.getContent()
                ),

                projectThumbnailResolver.toUrl(project),
                tags,
                users,
                files,
                project.getViewCount(),
                likeCount,
                isLiked,
                project.getCreatedAt()
        );
    }
}
