package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.dto.request.ProjectCreateRequest;
import com.campuspolio.domain.project.dto.request.ProjectPublishRequest;
import com.campuspolio.domain.project.dto.request.ProjectUpdateRequest;
import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectStatus;
import com.campuspolio.domain.project.entity.ProjectTag;
import com.campuspolio.domain.project.repository.ProjectRepository;
import com.campuspolio.domain.project.repository.ProjectTagRepository;
import com.campuspolio.domain.project.repository.TagRepository;
import com.campuspolio.domain.project.repository.UserProjectRepository;
import com.campuspolio.domain.project.validator.ProjectPublishValidator;
import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 임시저장 → 이어서 저장 (실제 JPA + H2, 요청마다 영속성 컨텍스트를 비워 별도 요청처럼 실행)
 * 본문·썸네일 변환은 각 Resolver 단위 테스트에서 검증하고, 여기서는 그대로 통과시킨다.
 */
@DataJpaTest
@ActiveProfiles("test")
class ProjectServiceDraftSaveTest {

    @Autowired TestEntityManager em;
    @Autowired ProjectRepository projectRepository;
    @Autowired UserRepository userRepository;
    @Autowired UserProjectRepository userProjectRepository;
    @Autowired TagRepository tagRepository;
    @Autowired ProjectTagRepository projectTagRepository;

    private final ProjectThumbnailResolver thumbnailResolver = mock(ProjectThumbnailResolver.class);
    private final ProjectContentResolver contentResolver = mock(ProjectContentResolver.class);

    private ProjectService projectService;
    private Long ownerId;
    private Long projectId;

    @BeforeEach
    void setUp() {
        projectService = new ProjectService(
                projectRepository, userRepository, userProjectRepository, tagRepository,
                projectTagRepository, new ProjectPublishValidator(), thumbnailResolver, contentResolver);

        when(contentResolver.toStoredContent(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(contentResolver.toStoredContent(any(), any(), anyBoolean())).thenAnswer(inv -> inv.getArgument(1));
        when(thumbnailResolver.toStoredKey(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(thumbnailResolver.toStoredKey(any(), any(), anyBoolean())).thenAnswer(inv -> inv.getArgument(1));

        User owner = User.createGoogleUser("owner@test.com", "google-owner");
        owner.verifyUniversity();
        ownerId = userRepository.save(owner).getId();
        projectId = projectService.createProject(ownerId, new ProjectCreateRequest("제목", "설명")).projectId();
        newRequest();
    }

    /** 다음 호출을 별도 요청처럼: 쌓인 변경을 DB에 쓰고 영속성 컨텍스트를 비운다 */
    private void newRequest() {
        em.flush();
        em.clear();
    }

    private void save(List<String> tags) {
        projectService.updateProject(ownerId, projectId,
                new ProjectUpdateRequest("제목", "설명", "본문", null, tags));
        newRequest();
    }

    private List<String> savedTags() {
        Project project = projectRepository.findById(projectId).orElseThrow();
        return projectTagRepository.findAllByProject(project).stream()
                .map(ProjectTag::getTag).map(t -> t.getTagName()).sorted().toList();
    }

    @Test
    @DisplayName("태그가 있는 Draft를 같은 태그로 여러 번 다시 저장해도 500(중복 키)이 나지 않는다")
    void resaveSameTags() {
        save(List.of("ai", "web"));
        save(List.of("ai", "web"));
        save(List.of("web", "ai"));

        assertThat(savedTags()).containsExactly("ai", "web");
    }

    @Test
    @DisplayName("태그 일부 유지·전부 교체·비우기·요청 안 중복이 모두 저장된다")
    void tagChanges() {
        save(List.of("ai", "web"));

        save(List.of("ai", "app"));
        assertThat(savedTags()).containsExactly("ai", "app");

        save(List.of("ux"));
        assertThat(savedTags()).containsExactly("ux");

        save(List.of("ux", "ux", "ai"));
        assertThat(savedTags()).containsExactly("ai", "ux");

        save(List.of());
        assertThat(savedTags()).isEmpty();
    }

    @Test
    @DisplayName("발행 후 같은 태그로 수정 저장해도 된다")
    void publishThenResave() {
        save(List.of("ai"));
        projectService.publishProject(ownerId, projectId, new ProjectPublishRequest(
                "제목", "설명", "가".repeat(40), "projects/1/a.png", List.of("ai")));
        newRequest();

        save(List.of("ai"));

        assertThat(savedTags()).containsExactly("ai");
        assertThat(projectRepository.findById(projectId).orElseThrow().getStatus())
                .isEqualTo(ProjectStatus.PUBLISHED);
    }

    @Test
    @DisplayName("삭제 이미지 허용 플래그: Draft 저장만 true, 발행된 프로젝트 수정·발행은 false")
    void allowDeletedOnlyForDraft() {
        save(List.of());
        verify(contentResolver).toStoredContent(any(), eq("본문"), eq(true));
        verify(thumbnailResolver).toStoredKey(any(), eq(null), eq(true));

        projectService.publishProject(ownerId, projectId, new ProjectPublishRequest(
                "제목", "설명", "가".repeat(40), "thumb-key", List.of()));
        newRequest();
        verify(contentResolver).toStoredContent(any(), eq("가".repeat(40)));
        verify(thumbnailResolver).toStoredKey(any(), eq("thumb-key"));

        projectService.updateProject(ownerId, projectId,
                new ProjectUpdateRequest("제목", "설명", "발행 후 본문", "thumb-key", List.of()));
        verify(contentResolver).toStoredContent(any(), eq("발행 후 본문"), eq(false));
        verify(thumbnailResolver).toStoredKey(any(), eq("thumb-key"), eq(false));
    }

    @Test
    @DisplayName("본문 검증에서 400이 나면 태그도 바뀌지 않는다(트랜잭션 전체 실패)")
    void invalidContentDoesNotTouchTags() {
        save(List.of("ai"));
        when(contentResolver.toStoredContent(any(), eq("bad"), anyBoolean()))
                .thenThrow(new CustomException(ErrorCode.PROJECT_CONTENT_IMAGE_INVALID));

        assertThatThrownBy(() -> projectService.updateProject(ownerId, projectId,
                new ProjectUpdateRequest("제목", "설명", "bad", null, List.of("web"))))
                .isInstanceOf(CustomException.class);
        em.clear();

        assertThat(savedTags()).containsExactly("ai");
    }
}
