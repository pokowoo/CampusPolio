package com.campuspolio.domain.auth.controller;

import com.campuspolio.domain.auth.dto.EmailAuthResponse;
import com.campuspolio.domain.auth.dto.EmailSendRequest;
import com.campuspolio.domain.auth.dto.EmailVerifyRequest;
import com.campuspolio.domain.auth.service.EmailAuthService;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.config.WebConfig;
import com.campuspolio.global.security.AuthenticatedUserArgumentResolver;
import com.campuspolio.global.security.JwtProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EmailAuthController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({
        WebConfig.class,
        AuthenticatedUserArgumentResolver.class
})
class EmailAuthControllerTest {

    private static final Long USER_ID = 1L;

    @MockitoBean
    private JwtProvider jwtProvider;

    // JwtAuthenticationFilter 빈이 탈퇴 사용자 확인에 UserRepository를 쓴다.
    @MockitoBean
    private UserRepository userRepository;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EmailAuthService emailAuthService;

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
    @DisplayName("인증 정보가 없으면 인증번호 발송 요청 시 401을 반환한다")
    void send_withoutAuthentication_returnsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/auth/email/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {
                          "email": "user@korea.ac.kr"
                        }
                        """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("인증된 사용자는 인증번호 발송에 성공한다")
    void send_authenticated_success() throws Exception {
        authenticate(USER_ID);

        when(emailAuthService.sendCode(eq(USER_ID), any(EmailSendRequest.class)))
                .thenReturn(new EmailAuthResponse("인증번호가 발송되었습니다."));

        mockMvc.perform(post("/api/auth/email/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {
                          "email": "user@korea.ac.kr"
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.message").value("인증번호가 발송되었습니다."));
    }

    @Test
    @DisplayName("인증된 사용자는 이메일 인증에 성공한다")
    void verify_authenticated_success() throws Exception {
        authenticate(USER_ID);

        when(emailAuthService.verifyCode(eq(USER_ID), any(EmailVerifyRequest.class)))
                .thenReturn(new EmailAuthResponse("이메일 인증이 완료되었습니다."));

        mockMvc.perform(post("/api/auth/email/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {
                          "email": "user@korea.ac.kr",
                          "code": "123456"
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.message").value("이메일 인증이 완료되었습니다."));
    }

    @Test
    @DisplayName("인증번호가 6자리 숫자가 아니면 400을 반환한다")
    void verify_invalidCode_returnsBadRequest() throws Exception {
        authenticate(USER_ID);

        mockMvc.perform(post("/api/auth/email/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {
                          "email": "user@korea.ac.kr",
                          "code": "123"
                        }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }
}
