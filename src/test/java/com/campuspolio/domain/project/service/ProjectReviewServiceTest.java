package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.dto.response.ProjectReviewResponse;
import com.campuspolio.domain.project.dto.response.ReviewCategory;
import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFile;
import com.campuspolio.domain.project.repository.ProjectFileRepository;
import com.campuspolio.domain.project.repository.ProjectRepository;
import com.campuspolio.domain.project.validator.ProjectFileValidator;
import com.campuspolio.domain.project.validator.ProjectPermissionValidator;
import com.campuspolio.global.claude.ClaudeClient;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ClaudeClient가 던진 오류 코드가 ProjectReviewService를 거쳐도
 * 다른 오류(PARSE_ERROR나 일반 500)로 바뀌지 않는지 확인한다.
 * 코드 파일은 presigned URL로 내려받으므로 로컬 HTTP 서버로 흉내 낸다.
 */
class ProjectReviewServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long PROJECT_ID = 10L;

    private static final String VALID_REVIEW_JSON = """
            {
              "totalScore": 82,
              "summary": "전체적으로 읽기 쉽다.",
              "categories": [
                {"category": "CODE_STYLE", "score": 80, "comment": "일관적이다."},
                {"category": "READABILITY", "score": 85, "comment": "이름이 명확하다."}
              ],
              "criticalIssues": [],
              "warnings": [],
              "strengths": [{"title": "단순함", "description": "구조가 단순하다."}],
              "interviewQuestions": ["왜 이 구조를 골랐나요?"],
              "refactoringSuggestions": []
            }
            """;

    private HttpServer fileServer;

    private ProjectRepository projectRepository;
    private ProjectFileRepository projectFileRepository;
    private ClaudeClient claudeClient;
    private S3Uploader s3Uploader;
    private ProjectFileValidator projectFileValidator;

    private ProjectReviewService projectReviewService;

    @BeforeEach
    void setUp() throws IOException {
        fileServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fileServer.createContext("/code.java", exchange -> {
            byte[] body = "class A {}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        fileServer.start();

        projectRepository = mock(ProjectRepository.class);
        projectFileRepository = mock(ProjectFileRepository.class);
        claudeClient = mock(ClaudeClient.class);
        s3Uploader = mock(S3Uploader.class);
        projectFileValidator = mock(ProjectFileValidator.class);

        projectReviewService = new ProjectReviewService(
                projectRepository,
                projectFileRepository,
                claudeClient,
                // Spring Boot가 만드는 ObjectMapper와 같은 기본값(모르는 필드 무시 등)을 쓴다.
                Jackson2ObjectMapperBuilder.json().build(),
                s3Uploader,
                mock(ProjectPermissionValidator.class),
                projectFileValidator
        );

        Project project = Project.createDraft("제목", "설명");
        ProjectFile codeFile = ProjectFile.create(
                project, "A.java", "review/A.java", "text/plain", 10L
        );

        when(projectRepository.findByIdAndDeletedAtIsNull(PROJECT_ID))
                .thenReturn(Optional.of(project));
        when(projectFileRepository.findAllByProjectAndDeletedAtIsNull(project))
                .thenReturn(List.of(codeFile));
        when(projectFileValidator.isReviewSource(any()))
                .thenReturn(true);
        when(s3Uploader.getPresignedUrl(anyString()))
                .thenReturn("http://127.0.0.1:" + fileServer.getAddress().getPort() + "/code.java");
    }

    @AfterEach
    void tearDown() {
        fileServer.stop(0);
    }

    @Test
    @DisplayName("Claude 응답이 잘리면 서비스도 PROJECT_REVIEW_TRUNCATED를 그대로 던진다")
    void reviewProject_truncated_propagatesErrorCode() {
        when(claudeClient.review(anyString()))
                .thenThrow(new CustomException(ErrorCode.PROJECT_REVIEW_TRUNCATED));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_TRUNCATED);
    }

    @Test
    @DisplayName("Claude가 거절하면 서비스도 PROJECT_REVIEW_REFUSED를 그대로 던진다")
    void reviewProject_refused_propagatesErrorCode() {
        when(claudeClient.review(anyString()))
                .thenThrow(new CustomException(ErrorCode.PROJECT_REVIEW_REFUSED));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_REFUSED);
    }

    @Test
    @DisplayName("Claude 호출이 실패하면 서비스도 PROJECT_REVIEW_UPSTREAM_ERROR를 그대로 던진다")
    void reviewProject_upstreamError_propagatesErrorCode() {
        when(claudeClient.review(anyString()))
                .thenThrow(new CustomException(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("응답이 JSON이 아니면 PROJECT_REVIEW_PARSE_ERROR를 던진다")
    void reviewProject_nonJsonResponse_throwsParseError() {
        when(claudeClient.review(anyString()))
                .thenReturn("JSON이 아닌 응답");

        assertErrorCode(ErrorCode.PROJECT_REVIEW_PARSE_ERROR);
    }

    @Test
    @DisplayName("올바른 JSON 응답이면 코드 블록 표시를 벗기고 리뷰 결과로 변환한다")
    void reviewProject_validJson_returnsParsedReview() {
        when(claudeClient.review(anyString()))
                .thenReturn("```json\n" + VALID_REVIEW_JSON + "\n```");

        ProjectReviewResponse response = projectReviewService.reviewProject(USER_ID, PROJECT_ID);

        assertThat(response.totalScore()).isEqualTo(82);
        assertThat(response.summary()).isEqualTo("전체적으로 읽기 쉽다.");
        assertThat(response.categories())
                .extracting(ReviewCategory::category, ReviewCategory::score)
                .containsExactly(tuple("CODE_STYLE", 80), tuple("READABILITY", 85));
        assertThat(response.criticalIssues()).isEmpty();
        assertThat(response.interviewQuestions()).containsExactly("왜 이 구조를 골랐나요?");
    }

    @Test
    @DisplayName("내려받은 코드 파일 내용이 프롬프트에 들어간다")
    void reviewProject_includesDownloadedCodeInPrompt() {
        when(claudeClient.review(anyString()))
                .thenReturn(VALID_REVIEW_JSON);

        projectReviewService.reviewProject(USER_ID, PROJECT_ID);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(claudeClient).review(prompt.capture());
        assertThat(prompt.getValue())
                .contains("=== A.java ===")
                .contains("class A {}");
    }

    private void assertErrorCode(ErrorCode expected) {
        assertThatThrownBy(() -> projectReviewService.reviewProject(USER_ID, PROJECT_ID))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(expected));
    }
}
