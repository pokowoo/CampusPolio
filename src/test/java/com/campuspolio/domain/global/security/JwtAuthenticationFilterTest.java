
package com.campuspolio.global.security;

import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.exception.ErrorCode;
import com.campuspolio.global.security.JwtProvider.AccessTokenValidationResult;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.campuspolio.global.security.JwtAuthenticationFilter.AUTH_ERROR_CODE_ATTRIBUTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    private static final Long USER_ID = 1L;
    private static final String ACCESS_TOKEN = "valid-access-token";
    private static final String REFRESH_TOKEN = "valid-refresh-token";

    @Mock
    private JwtProvider jwtProvider;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("유효한 Access Token이고 활성 사용자면 SecurityContext에 사용자 ID를 저장한다")
    void doFilter_validAccessToken_authenticatesUser() throws Exception {
        // given
        MockHttpServletRequest request = createRequest(ACCESS_TOKEN);

        when(jwtProvider.validateAccessTokenResult(ACCESS_TOKEN))
                .thenReturn(AccessTokenValidationResult.VALID);
        when(jwtProvider.getUserId(ACCESS_TOKEN))
                .thenReturn(USER_ID);
        when(userRepository.findById(USER_ID))
                .thenReturn(Optional.of(activeUser()));

        // when
        executeFilter(request);

        // then
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isEqualTo(USER_ID);
        assertThat(authentication.getAuthorities()).isEmpty();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE)).isNull();
    }

    @Test
    @DisplayName("Access Token 쿠키가 없으면 인증하지 않고 AUTH_REQUIRED를 기록한다")
    void doFilter_withoutToken_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = new MockHttpServletRequest();

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.AUTH_REQUIRED);

        verifyNoInteractions(jwtProvider, userRepository);
    }

    @Test
    @DisplayName("유효하지 않은 Access Token이면 인증하지 않고 ACCESS_TOKEN_INVALID를 기록한다")
    void doFilter_invalidAccessToken_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("invalid-token");

        when(jwtProvider.validateAccessTokenResult("invalid-token"))
                .thenReturn(AccessTokenValidationResult.INVALID);

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.ACCESS_TOKEN_INVALID);

        verify(jwtProvider, never()).getUserId(anyString());
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("만료된 Access Token이면 인증하지 않고 ACCESS_TOKEN_EXPIRED를 기록한다")
    void doFilter_expiredAccessToken_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("expired-token");

        when(jwtProvider.validateAccessTokenResult("expired-token"))
                .thenReturn(AccessTokenValidationResult.EXPIRED);

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.ACCESS_TOKEN_EXPIRED);

        verify(jwtProvider, never()).getUserId(anyString());
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Refresh Token은 Access Token 인증에 사용할 수 없다")
    void doFilter_refreshToken_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest(REFRESH_TOKEN);

        // 토큰 종류가 ACCESS가 아니면 JwtProvider는 INVALID를 돌려준다.
        // 이 계약 자체는 JwtProviderTest.validateAccessTokenResult_refreshToken_returnsInvalid가 검증한다.
        when(jwtProvider.validateAccessTokenResult(REFRESH_TOKEN))
                .thenReturn(AccessTokenValidationResult.INVALID);

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.ACCESS_TOKEN_INVALID);

        verify(jwtProvider, never()).getUserId(anyString());
    }

    @Test
    @DisplayName("탈퇴한 사용자의 토큰이면 인증하지 않고 AUTH_REQUIRED를 기록한다")
    void doFilter_withdrawnUser_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest(ACCESS_TOKEN);

        User withdrawnUser = activeUser();
        withdrawnUser.withdraw();

        when(jwtProvider.validateAccessTokenResult(ACCESS_TOKEN))
                .thenReturn(AccessTokenValidationResult.VALID);
        when(jwtProvider.getUserId(ACCESS_TOKEN))
                .thenReturn(USER_ID);
        when(userRepository.findById(USER_ID))
                .thenReturn(Optional.of(withdrawnUser));

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.AUTH_REQUIRED);
    }

    @Test
    @DisplayName("토큰의 사용자가 DB에 없으면 인증하지 않고 AUTH_REQUIRED를 기록한다")
    void doFilter_userNotFound_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest(ACCESS_TOKEN);

        when(jwtProvider.validateAccessTokenResult(ACCESS_TOKEN))
                .thenReturn(AccessTokenValidationResult.VALID);
        when(jwtProvider.getUserId(ACCESS_TOKEN))
                .thenReturn(USER_ID);
        when(userRepository.findById(USER_ID))
                .thenReturn(Optional.empty());

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.AUTH_REQUIRED);
    }

    @Test
    @DisplayName("사용자 ID 형식이 잘못된 토큰이면 인증하지 않고 ACCESS_TOKEN_INVALID를 기록한다")
    void doFilter_invalidSubject_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("bad-subject-token");

        // subject가 숫자가 아니면 검증은 VALID지만 getUserId가 NumberFormatException을 던진다.
        when(jwtProvider.validateAccessTokenResult("bad-subject-token"))
                .thenReturn(AccessTokenValidationResult.VALID);
        when(jwtProvider.getUserId("bad-subject-token"))
                .thenThrow(new NumberFormatException("For input string: \"abc\""));

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.ACCESS_TOKEN_INVALID);

        verify(userRepository, never()).findById(any());
    }

    @Test
    @DisplayName("사용자 ID를 읽는 중 JWT 예외가 나면 인증하지 않고 ACCESS_TOKEN_INVALID를 기록한다")
    void doFilter_jwtExceptionOnUserId_doesNotAuthenticate() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("malformed-token");

        when(jwtProvider.validateAccessTokenResult("malformed-token"))
                .thenReturn(AccessTokenValidationResult.VALID);
        when(jwtProvider.getUserId("malformed-token"))
                .thenThrow(new JwtException("Invalid JWT"));

        // when
        executeFilter(request);

        // then
        assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isNull();
        assertThat(request.getAttribute(AUTH_ERROR_CODE_ATTRIBUTE))
                .isEqualTo(ErrorCode.ACCESS_TOKEN_INVALID);

        verify(userRepository, never()).findById(any());
    }

    @Test
    @DisplayName("토큰 검증 결과와 관계없이 다음 필터로 요청을 전달한다")
    void doFilter_invalidToken_continuesFilterChain() throws Exception {
        // given
        MockHttpServletRequest request = createRequest("invalid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean chainExecuted = new AtomicBoolean(false);

        when(jwtProvider.validateAccessTokenResult("invalid-token"))
                .thenReturn(AccessTokenValidationResult.INVALID);

        FilterChain filterChain = (req, res) ->
                chainExecuted.set(true);

        // when
        jwtAuthenticationFilter.doFilter(
                request,
                response,
                filterChain
        );

        // then
        assertThat(chainExecuted).isTrue();
    }

    private User activeUser() {
        return User.createGoogleUser("user@test.com", "google-id");
    }

    private MockHttpServletRequest createRequest(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new jakarta.servlet.http.Cookie(
                "accessToken",
                token
        ));
        return request;
    }

    private void executeFilter(
            MockHttpServletRequest request
    ) throws IOException, jakarta.servlet.ServletException {

        jwtAuthenticationFilter.doFilter(
                request,
                new MockHttpServletResponse(),
                (req, res) -> {
                    // 다음 필터 실행
                }
        );
    }
}
