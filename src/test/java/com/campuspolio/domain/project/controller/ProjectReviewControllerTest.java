package com.campuspolio.domain.project.controller;

import com.campuspolio.domain.project.dto.response.ProjectReviewResponse;
import com.campuspolio.domain.project.service.ProjectReviewService;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.config.WebConfig;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.campuspolio.global.exception.GlobalExceptionHandler;
import com.campuspolio.global.security.AuthenticatedUserArgumentResolver;
import com.campuspolio.global.security.JwtProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI 리뷰 오류 코드가 실제 HTTP 응답(상태 코드와 code 필드)으로 나가는지 확인한다.
 */
@WebMvcTest(ProjectReviewController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({
        WebConfig.class,
        AuthenticatedUserArgumentResolver.class,
        GlobalExceptionHandler.class
})
class ProjectReviewControllerTest {

    private static final Long USER_ID = 1L;
    private static final Long PROJECT_ID = 10L;
    private static final String REVIEW_URL = "/api/projects/" + PROJECT_ID + "/review";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtProvider jwtProvider;

    // JwtAuthenticationFilter 빈이 탈퇴 사용자 확인에 UserRepository를 쓴다.
    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private ProjectReviewService projectReviewService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // 필터를 끈 테스트이므로 JwtAuthenticationFilter가 만들 인증 정보를 직접 넣는다.
    private void authenticate(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId, null, List.of())
        );
    }

    @Test
    @DisplayName("리뷰에 성공하면 200과 리뷰 결과를 돌려준다")
    void review_success_returnsReview() throws Exception {
        authenticate(USER_ID);

        when(projectReviewService.reviewProject(USER_ID, PROJECT_ID))
                .thenReturn(new ProjectReviewResponse(
                        82, "요약", List.of(), List.of(), List.of(), List.of(), List.of(), List.of()
                ));

        mockMvc.perform(post(REVIEW_URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalScore").value(82))
                .andExpect(jsonPath("$.data.summary").value("요약"));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = ErrorCode.class, names = {
            "PROJECT_REVIEW_UPSTREAM_ERROR",
            "PROJECT_REVIEW_UPSTREAM_REJECTED",
            "PROJECT_REVIEW_PARSE_ERROR",
            "PROJECT_REVIEW_TRUNCATED",
            "PROJECT_REVIEW_REFUSED",
            "PROJECT_REVIEW_EMPTY_RESPONSE"
    })
    @DisplayName("AI 쪽 오류는 502와 해당 오류 코드로 응답한다")
    void review_aiError_returnsBadGateway(ErrorCode errorCode) throws Exception {
        authenticate(USER_ID);

        when(projectReviewService.reviewProject(USER_ID, PROJECT_ID))
                .thenThrow(new CustomException(errorCode));

        mockMvc.perform(post(REVIEW_URL))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(errorCode.name()))
                .andExpect(jsonPath("$.message").value(errorCode.getMessage()));
    }

    @Test
    @DisplayName("리뷰할 코드가 AI 입력 한도를 넘으면 400과 PROJECT_REVIEW_INPUT_TOO_LARGE로 응답한다")
    void review_inputTooLarge_returnsBadRequest() throws Exception {
        authenticate(USER_ID);

        when(projectReviewService.reviewProject(USER_ID, PROJECT_ID))
                .thenThrow(new CustomException(ErrorCode.PROJECT_REVIEW_INPUT_TOO_LARGE));

        mockMvc.perform(post(REVIEW_URL))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("PROJECT_REVIEW_INPUT_TOO_LARGE"));
    }

    @Test
    @DisplayName("인증 정보가 없으면 401을 반환하고 리뷰를 요청하지 않는다")
    void review_withoutAuthentication_returnsUnauthorized() throws Exception {
        mockMvc.perform(post(REVIEW_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));

        verify(projectReviewService, never()).reviewProject(any(), any());
    }
}
