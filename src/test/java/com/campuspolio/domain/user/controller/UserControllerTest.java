package com.campuspolio.domain.user.controller;

import com.campuspolio.domain.user.dto.UserMeResponse;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.domain.user.service.UserService;
import com.campuspolio.global.config.WebConfig;
import com.campuspolio.global.exception.GlobalExceptionHandler;
import com.campuspolio.global.security.AuthenticatedUserArgumentResolver;
import com.campuspolio.global.security.JwtProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(UserController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({
        WebConfig.class,
        AuthenticatedUserArgumentResolver.class,
        GlobalExceptionHandler.class
})
class UserControllerTest {

    private static final Long USER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtProvider jwtProvider;

    // JwtAuthenticationFilter 빈이 탈퇴 사용자 확인에 UserRepository를 쓴다.
    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private UserService userService;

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
    @DisplayName("인증 정보가 없으면 내 정보 조회 시 401을 반환한다")
    void me_withoutAuthentication_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/users/me")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));

        verify(userService, never()).getMe(any());
    }

    @Test
    @DisplayName("인증된 사용자는 내 정보를 조회한다")
    void me_authenticated_returnsUserInfo() throws Exception {
        authenticate(USER_ID);

        UserMeResponse response = new UserMeResponse(
                USER_ID,
                "user@gmail.com",
                false
        );

        when(userService.getMe(USER_ID))
                .thenReturn(response);

        mockMvc.perform(get("/api/users/me")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(1))
                .andExpect(jsonPath("$.data.email").value("user@gmail.com"))
                .andExpect(jsonPath("$.data.universityVerified").value(false));

        verify(userService).getMe(USER_ID);
    }

    @Test
    @DisplayName("인증 정보가 없으면 회원 탈퇴 시 401을 반환한다")
    void withdraw_withoutAuthentication_returnsUnauthorized() throws Exception {
        mockMvc.perform(delete("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));

        verify(userService, never()).withdraw(any());
    }

    @Test
    @DisplayName("인증된 사용자는 회원 탈퇴에 성공하고 JWT 쿠키가 삭제된다")
    void withdraw_authenticated_successAndDeletesCookies() throws Exception {
        authenticate(USER_ID);

        MvcResult result = mockMvc.perform(delete("/api/users/me"))
                .andExpect(status().isNoContent())
                .andReturn();

        verify(userService).withdraw(USER_ID);

        List<String> setCookies =
                result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);

        // 브라우저가 쿠키를 지우려면 Path, Secure, SameSite가 로그인 때 발급한 쿠키와 같아야 한다.
        assertThat(setCookies)
                .anySatisfy(cookie -> assertDeletedCookie(cookie, "accessToken"));

        assertThat(setCookies)
                .anySatisfy(cookie -> assertDeletedCookie(cookie, "refreshToken"));
    }

    private static void assertDeletedCookie(String cookie, String name) {
        assertThat(cookie)
                .startsWith(name + "=;")
                .contains("Max-Age=0")
                .contains("Path=/")
                .contains("Secure")
                .contains("HttpOnly")
                .contains("SameSite=None");
    }
}
