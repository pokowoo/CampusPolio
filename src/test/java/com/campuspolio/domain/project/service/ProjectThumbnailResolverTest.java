package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFile;
import com.campuspolio.domain.project.repository.ProjectFileRepository;
import com.campuspolio.domain.project.validator.ProjectFileValidator;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProjectThumbnailResolverTest {

    private final ProjectFileRepository projectFileRepository = mock(ProjectFileRepository.class);
    private final Map<String, ProjectFile> liveFiles = new HashMap<>();
    private final Map<String, ProjectFile> deletedFiles = new HashMap<>();

    private S3Presigner presigner;
    private S3Uploader s3Uploader;
    private ProjectThumbnailResolver resolver;
    private Project project;
    private Project otherProject;

    @BeforeEach
    void setUp() {
        presigner = S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("AKIATESTTEST", "test-secret")))
                .build();
        s3Uploader = new S3Uploader(null, presigner);
        ReflectionTestUtils.setField(s3Uploader, "bucket", "test-bucket");
        resolver = new ProjectThumbnailResolver(s3Uploader, projectFileRepository, new ProjectFileValidator());

        project = projectWithId(4L);
        otherProject = projectWithId(9L);

        when(projectFileRepository.findByProjectAndS3KeyAndDeletedAtIsNull(any(), any()))
                .thenAnswer(inv -> Optional.ofNullable(liveFiles.get((String) inv.getArgument(1))));
        when(projectFileRepository.existsByProjectAndS3KeyAndDeletedAtIsNotNull(any(), any()))
                .thenAnswer(inv -> deletedFiles.containsKey((String) inv.getArgument(1)));
    }

    @AfterEach
    void tearDown() {
        presigner.close();
    }

    private static Project projectWithId(Long id) {
        Project p = Project.createDraft("t", "d");
        ReflectionTestUtils.setField(p, "id", id);
        return p;
    }

    private String upload(Project owner, String fileName) {
        String key = S3Uploader.projectKeyPrefix(owner.getId()) + UUID.randomUUID() + "-" + fileName;
        liveFiles.put(key, ProjectFile.create(owner, fileName, key, "image/png", 10L));
        return key;
    }

    private void deleteFile(String key) {
        deletedFiles.put(key, liveFiles.remove(key));
    }

    private void storeThumbnail(String value) {
        ReflectionTestUtils.setField(project, "thumbnail", value);
    }

    @Test
    @DisplayName("업로드 URL·조회 URL·key 모두 같은 key로 저장된다")
    void storesKey() {
        String key = upload(project, "image (1).png");
        String url = s3Uploader.getPresignedUrl(key);

        assertThat(resolver.toStoredKey(project, url)).isEqualTo(key);
        assertThat(resolver.toStoredKey(project, "  " + url + "  ")).isEqualTo(key);
        assertThat(resolver.toStoredKey(project, key)).isEqualTo(key);
        assertThat(resolver.toStoredKey(project, null)).isNull();
        assertThat(resolver.toStoredKey(project, " ")).isNull();
    }

    @Test
    @DisplayName("외부 URL·다른 프로젝트·올린 적 없는 key·이미지가 아닌 파일은 400 (Draft 포함)")
    void rejects() {
        String other = upload(otherProject, "o.png");
        String javaKey = S3Uploader.projectKeyPrefix(4L) + UUID.randomUUID() + "-A.java";
        liveFiles.put(javaKey, ProjectFile.create(project, "A.java", javaKey, "text/plain", 10L));

        for (boolean draft : new boolean[]{true, false}) {
            assertInvalid(() -> resolver.toStoredKey(project, "https://evil.example.com/a.png", draft));
            assertInvalid(() -> resolver.toStoredKey(project, s3Uploader.getPresignedUrl(other), draft));
            assertInvalid(() -> resolver.toStoredKey(project, S3Uploader.projectKeyPrefix(4L) + "never.png", draft));
            assertInvalid(() -> resolver.toStoredKey(project, javaKey, draft));
        }
    }

    @Test
    @DisplayName("삭제한 썸네일: Draft는 null로 비우고, 발행·발행된 프로젝트 수정은 400")
    void deletedThumbnail() {
        String key = upload(project, "t.png");
        String oldUrl = s3Uploader.getPresignedUrl(key);
        deleteFile(key);

        assertThat(resolver.toStoredKey(project, oldUrl, true)).isNull();
        assertInvalid(() -> resolver.toStoredKey(project, oldUrl, false));
        assertInvalid(() -> resolver.toStoredKey(project, oldUrl));
    }

    @Test
    @DisplayName("다른 프로젝트의 삭제된 파일은 Draft에서도 400")
    void otherProjectDeleted() {
        String key = upload(otherProject, "o.png");
        deleteFile(key);

        assertInvalid(() -> resolver.toStoredKey(project, key, true));
    }

    @Test
    @DisplayName("조회: 살아 있는 이미지는 presigned URL, 삭제·다른 프로젝트·이미지 아님은 null")
    void toUrl() {
        String live = upload(project, "a.png");
        storeThumbnail(live);
        assertThat(resolver.toUrl(project)).contains("X-Amz-Signature");

        String deleted = upload(project, "d.png");
        deleteFile(deleted);
        storeThumbnail(deleted);
        assertThat(resolver.toUrl(project)).isNull();

        storeThumbnail(upload(otherProject, "o.png"));
        assertThat(resolver.toUrl(project)).isNull();

        storeThumbnail(S3Uploader.projectKeyPrefix(4L) + "x-A.java");
        assertThat(resolver.toUrl(project)).isNull();
    }

    @Test
    @DisplayName("조회: 예전에 presigned URL로 저장된 값은 새 URL로, 외부 값은 그대로, 비어 있으면 null")
    void toUrlLegacy() {
        String key = upload(project, "a.png");
        storeThumbnail(s3Uploader.getPresignedUrl(key));
        assertThat(resolver.toUrl(project)).contains("X-Amz-Signature");

        storeThumbnail("https://example.com/legacy.png");
        assertThat(resolver.toUrl(project)).isEqualTo("https://example.com/legacy.png");

        storeThumbnail(null);
        assertThat(resolver.toUrl(project)).isNull();
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(CustomException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROJECT_THUMBNAIL_INVALID);
    }
}
