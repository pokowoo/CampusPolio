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
import org.junit.jupiter.api.Nested;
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

/**
 * 본문 이미지 URL ↔ S3 key 변환.
 * presigned URL은 실제 AWS SDK로 만든다(가짜 자격증명, 네트워크 호출 없음).
 */
class ProjectContentResolverTest {

    private static final String BUCKET = "test-bucket";

    private final ProjectFileRepository projectFileRepository = mock(ProjectFileRepository.class);
    private final Map<String, ProjectFile> liveFiles = new HashMap<>();
    private final Map<String, ProjectFile> deletedFiles = new HashMap<>();

    private S3Presigner presigner;
    private S3Uploader s3Uploader;
    private ProjectContentResolver resolver;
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
        ReflectionTestUtils.setField(s3Uploader, "bucket", BUCKET);
        resolver = new ProjectContentResolver(s3Uploader, projectFileRepository, new ProjectFileValidator());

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

    private String url(String key) {
        return s3Uploader.getPresignedUrl(key);
    }

    /** 저장 → 다시 열기 → 그대로 다시 저장했을 때 저장값이 같아야 한다 */
    private String assertStableRoundTrip(String content) {
        String stored = resolver.toStoredContent(project, content, true);
        String shown = resolver.toDisplayContent(project, stored);
        assertThat(resolver.toStoredContent(project, shown, true)).isEqualTo(stored);
        assertThat(resolver.toStoredContent(project, shown, false)).isEqualTo(stored);
        return stored;
    }

    @Nested
    @DisplayName("저장(URL → key)")
    class Store {

        @Test
        @DisplayName("업로드한 이미지 URL은 key로 저장되고 presigned 서명은 남지 않는다")
        void basic() {
            String key = upload(project, "photo.png");

            String stored = resolver.toStoredContent(project, "글\n![a](" + url(key) + ")\n끝");

            assertThat(stored).isEqualTo("글\n![a](" + key + ")\n끝");
        }

        @Test
        @DisplayName("null·빈 본문은 그대로")
        void blank() {
            assertThat(resolver.toStoredContent(project, null)).isNull();
            assertThat(resolver.toStoredContent(project, "  ")).isEqualTo("  ");
        }

        @Test
        @DisplayName("이미지가 없는 본문, 외부 이미지, 일반 링크는 바꾸지 않는다")
        void untouched() {
            String key = upload(project, "photo.png");
            String content = "텍스트만\n![ext](https://example.com/a.png)\n[링크](" + url(key) + ")\n"
                    + "![wiki](https://en.wikipedia.org/wiki/A_(b).png)";

            assertThat(resolver.toStoredContent(project, content)).isEqualTo(content);
        }

        @Test
        @DisplayName("한글·공백 파일명은 인코딩된 key로 저장되고 다시 저장해도 같다")
        void koreanAndSpace() {
            String key = upload(project, "스크린샷 2026.png");

            String stored = assertStableRoundTrip("![a](" + url(key) + ")");

            assertThat(stored).doesNotContain(" ").contains("%EC%8A%A4");
        }

        @Test
        @DisplayName("괄호 파일명은 %28 %29로 저장되고 다시 열어 저장해도 같다")
        void parentheses() {
            String key = upload(project, "image (1).png");

            String stored = assertStableRoundTrip("![a](" + url(key) + ")");

            assertThat(stored).contains("image%20%281%29.png").doesNotContain("(1)");
        }

        @Test
        @DisplayName("캡션(큰따옴표·작은따옴표)과 꺾쇠 형식이 유지된다")
        void captionAndAngle() {
            String k1 = upload(project, "a.png");
            String k2 = upload(project, "b (2).png");
            String content = "![a](" + url(k1) + " \"캡션 글\")\n"
                    + "![a](" + url(k1) + " '작은 캡션')\n"
                    + "![b](<" + url(k2) + ">)\n"
                    + "![b](<" + url(k2) + "> \"캡션\")";

            String stored = assertStableRoundTrip(content);

            assertThat(stored).isEqualTo(
                    "![a](" + k1 + " \"캡션 글\")\n"
                            + "![a](" + k1 + " '작은 캡션')\n"
                            + "![b](<" + encoded(k2) + ">)\n"
                            + "![b](<" + encoded(k2) + "> \"캡션\")");
        }

        @Test
        @DisplayName("한 본문의 여러 이미지와 외부 이미지가 섞여도 각각 처리된다")
        void mixed() {
            String k1 = upload(project, "a.png");
            String k2 = upload(project, "b.png");
            String content = "![1](" + url(k1) + ") 중간 ![ext](https://example.com/x.png) ![2](" + url(k2) + ")";

            assertThat(assertStableRoundTrip(content))
                    .isEqualTo("![1](" + k1 + ") 중간 ![ext](https://example.com/x.png) ![2](" + k2 + ")");
        }

        @Test
        @DisplayName("다른 프로젝트의 이미지는 거부")
        void otherProject() {
            String key = upload(otherProject, "o.png");

            assertInvalid(() -> resolver.toStoredContent(project, "![a](" + url(key) + ")", true));
            assertInvalid(() -> resolver.toStoredContent(project, "![a](" + key + ")", false));
        }

        @Test
        @DisplayName("이 프로젝트 경로지만 올린 적 없는 key는 Draft에서도 거부")
        void neverUploaded() {
            String key = S3Uploader.projectKeyPrefix(4L) + "nope.png";

            assertInvalid(() -> resolver.toStoredContent(project, "![a](" + key + ")", true));
            assertInvalid(() -> resolver.toStoredContent(project, "![a](" + key + ")", false));
        }

        @Test
        @DisplayName("이미지가 아닌 파일(리뷰용 소스)은 거부")
        void nonImage() {
            String key = S3Uploader.projectKeyPrefix(4L) + UUID.randomUUID() + "-A.java";
            liveFiles.put(key, ProjectFile.create(project, "A.java", key, "text/plain", 10L));

            assertInvalid(() -> resolver.toStoredContent(project, "![a](" + url(key) + ")"));
        }
    }

    @Nested
    @DisplayName("삭제한 이미지가 본문에 남은 경우")
    class DeletedImage {

        @Test
        @DisplayName("Draft 저장: 거부하지 않고 key 그대로 저장 (예전 presigned URL로 보내도)")
        void draftKeeps() {
            String key = upload(project, "del (1).png");
            String oldUrl = url(key);
            String stored = resolver.toStoredContent(project, "![a](" + oldUrl + ")", true);
            deleteFile(key);

            // 다시 열기: 삭제된 파일에는 presigned URL을 만들지 않는다
            String shown = resolver.toDisplayContent(project, stored);
            assertThat(shown).isEqualTo(stored).doesNotContain("X-Amz");

            assertThat(resolver.toStoredContent(project, shown, true)).isEqualTo(stored);
            assertThat(resolver.toStoredContent(project, "![a](" + oldUrl + ")", true)).isEqualTo(stored);
        }

        @Test
        @DisplayName("발행·발행된 프로젝트 수정(strict): 400")
        void strictRejects() {
            String key = upload(project, "del.png");
            String stored = resolver.toStoredContent(project, "![a](" + url(key) + ")");
            deleteFile(key);

            assertInvalid(() -> resolver.toStoredContent(project, stored));
            assertInvalid(() -> resolver.toStoredContent(project, stored, false));
        }

        @Test
        @DisplayName("다른 프로젝트의 삭제된 이미지는 Draft에서도 400")
        void otherProjectDeleted() {
            String key = upload(otherProject, "o.png");
            deleteFile(key);

            assertInvalid(() -> resolver.toStoredContent(project, "![a](" + key + ")", true));
        }
    }

    @Nested
    @DisplayName("조회(key → presigned URL)")
    class Display {

        @Test
        @DisplayName("이 프로젝트의 이미지 key는 새 presigned URL로 바뀐다")
        void presigns() {
            String key = upload(project, "a.png");

            String shown = resolver.toDisplayContent(project, "![a](" + key + " \"캡션\")");

            assertThat(shown).startsWith("![a](https://" + BUCKET + ".s3.").contains("X-Amz-Signature")
                    .endsWith(" \"캡션\")");
        }

        @Test
        @DisplayName("이 수정 전에 괄호를 인코딩하지 않고 저장된 본문도 읽고, 다시 저장할 수 있다")
        void legacyRawParentheses() {
            String key = upload(project, "image (1).png");
            String legacy = "앞 ![x](" + key.replace(" ", "%20") + ") 뒤";

            String shown = resolver.toDisplayContent(project, legacy);

            assertThat(shown).contains("X-Amz-Signature").endsWith(") 뒤").doesNotContain(".png)");
            String restored = resolver.toStoredContent(project, shown, false);
            assertThat(restored).isEqualTo("앞 ![x](" + encoded(key) + ") 뒤");
        }

        @Test
        @DisplayName("다른 프로젝트 key·삭제된 파일·올린 적 없는 key는 presigned URL을 만들지 않는다")
        void noPresign() {
            String other = upload(otherProject, "o.png");
            String deleted = upload(project, "d.png");
            deleteFile(deleted);
            String never = S3Uploader.projectKeyPrefix(4L) + "never.png";
            String content = "![1](" + other + ") ![2](" + deleted + ") ![3](" + never + ")";

            assertThat(resolver.toDisplayContent(project, content)).isEqualTo(content);
        }
    }

    private static String encoded(String key) {
        return key.replace(" ", "%20").replace("(", "%28").replace(")", "%29");
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(CustomException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROJECT_CONTENT_IMAGE_INVALID);
    }
}
