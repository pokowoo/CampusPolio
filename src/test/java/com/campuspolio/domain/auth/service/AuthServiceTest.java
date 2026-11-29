
package com.campuspolio.domain.auth.service;

import com.campuspolio.domain.auth.client.GoogleOAuthClient;
import com.campuspolio.domain.auth.dto.AuthTokenResult;
import com.campuspolio.domain.auth.dto.GoogleUserInfo;
import com.campuspolio.domain.auth.dto.LoginRequest;
import com.campuspolio.domain.auth.dto.LoginResponse;
import com.campuspolio.domain.auth.entity.RefreshToken;
import com.campuspolio.domain.auth.repository.RefreshTokenRepository;
import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.entity.WithdrawnUserIdentity;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.domain.user.repository.WithdrawnUserIdentityRepository;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.campuspolio.global.security.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthServiceTest {

    private GoogleOAuthClient googleOAuthClient;
    private UserRepository userRepository;
    private WithdrawnUserIdentityRepository withdrawnUserIdentityRepository;
    private JwtProvider jwtProvider;
    private RefreshTokenRepository refreshTokenRepository;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        googleOAuthClient = mock(GoogleOAuthClient.class);
        userRepository = mock(UserRepository.class);
        withdrawnUserIdentityRepository =
                mock(WithdrawnUserIdentityRepository.class);
        jwtProvider = mock(JwtProvider.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);

        authService = new AuthService(
                googleOAuthClient,
                userRepository,
                withdrawnUserIdentityRepository,
                jwtProvider,
                refreshTokenRepository
        );

        setField(authService, "refreshTokenExpiration", 1209600000L);

        when(jwtProvider.generateAccessToken(anyLong()))
                .thenReturn("test-access-token");

        when(jwtProvider.generateRefreshToken(anyLong()))
                .thenReturn("test-refresh-token");

        when(jwtProvider.hashToken(anyString()))
                .thenReturn("hashed-refresh-token");
    }

    @Test
    @DisplayName("신규 Google 사용자가 로그인하면 유저를 생성하고 토큰을 발급한다")
    void login_newUser_createsUser() throws Exception {
        String idToken = "fake-id-token";
        String googleId = "google-sub-123";
        String email = "user@korea.ac.kr";

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo(googleId, email));

        when(userRepository.findByGoogleId(googleId))
                .thenReturn(Optional.empty());

        when(userRepository.save(any(User.class)))
                .thenAnswer(invocation -> {
                    User user = invocation.getArgument(0);
                    setId(user, 1L);
                    return user;
                });

        AuthTokenResult result =
                authService.login(new LoginRequest(idToken));

        LoginResponse response = result.loginResponse();

        assertThat(response.id()).isEqualTo(1L);
        assertThat(response.email()).isEqualTo(email);
        assertThat(response.universityVerified()).isFalse();

        assertThat(result.accessToken()).isEqualTo("test-access-token");
        assertThat(result.refreshToken()).isEqualTo("test-refresh-token");

        verify(userRepository).findByGoogleId(googleId);
        verify(userRepository).save(any(User.class));
        verify(jwtProvider).generateAccessToken(1L);
        verify(jwtProvider).generateRefreshToken(1L);
        verify(refreshTokenRepository).save(any(RefreshToken.class));
    }

    @Test
    @DisplayName("기존 사용자가 로그인하면 새 유저를 생성하지 않는다")
    void login_existingUser_doesNotCreateUser() throws Exception {
        String idToken = "fake-id-token";
        String googleId = "google-sub-123";
        String email = "user@korea.ac.kr";

        User existingUser = User.createGoogleUser(email, googleId);
        setId(existingUser, 1L);

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo(googleId, email));

        when(userRepository.findByGoogleId(googleId))
                .thenReturn(Optional.of(existingUser));

        AuthTokenResult result =
                authService.login(new LoginRequest(idToken));

        assertThat(result.loginResponse().id()).isEqualTo(1L);
        assertThat(result.loginResponse().email()).isEqualTo(email);

        verify(userRepository, never()).save(any(User.class));
        verify(refreshTokenRepository).save(any(RefreshToken.class));
    }

    @Test
    @DisplayName("탈퇴 후 30일 이내 로그인하면 기존 계정을 복구한다")
    void login_deletedUserWithin30Days_restoresUser() throws Exception {
        String idToken = "fake-id-token";
        String googleId = "google-sub-123";
        String email = "user@korea.ac.kr";

        User deletedUser = User.createGoogleUser(email, googleId);
        setId(deletedUser, 1L);
        deletedUser.withdraw();

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo(googleId, email));

        when(userRepository.findByGoogleId(googleId))
                .thenReturn(Optional.of(deletedUser));

        AuthTokenResult result =
                authService.login(new LoginRequest(idToken));

        assertThat(result.loginResponse().id()).isEqualTo(1L);
        assertThat(deletedUser.isActive()).isTrue();
        assertThat(deletedUser.getDeletedAt()).isNull();

        verify(userRepository, never()).save(any(User.class));
        verify(withdrawnUserIdentityRepository, never())
                .save(any(WithdrawnUserIdentity.class));
        verify(refreshTokenRepository).save(any(RefreshToken.class));
    }

    @Test
    @DisplayName("탈퇴 후 30일 초과 로그인하면 기존 식별정보를 보관하고 신규 계정을 생성한다")
    void login_deletedUserAfter30Days_createsNewUser() throws Exception {
        String idToken = "fake-id-token";
        String googleId = "google-sub-123";
        String email = "user@korea.ac.kr";

        User deletedUser = User.createGoogleUser(email, googleId);
        setId(deletedUser, 1L);

        // 31일 전에 탈퇴한 것으로 설정
        setField(
                deletedUser,
                "deletedAt",
                LocalDateTime.now().minusDays(31)
        );

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo(googleId, email));

        when(userRepository.findByGoogleId(googleId))
                .thenReturn(Optional.of(deletedUser));

        when(userRepository.save(any(User.class)))
                .thenAnswer(invocation -> {
                    User user = invocation.getArgument(0);
                    setId(user, 2L);
                    return user;
                });

        AuthTokenResult result =
                authService.login(new LoginRequest(idToken));

        // 신규 계정으로 로그인
        assertThat(result.loginResponse().id()).isEqualTo(2L);
        assertThat(result.loginResponse().email()).isEqualTo(email);

        // 기존 계정은 탈퇴 상태 유지
        assertThat(deletedUser.isDeleted()).isTrue();
        assertThat(deletedUser.getEmail())
                .isEqualTo("withdrawn+1@invalid.local");
        assertThat(deletedUser.getGoogleId())
                .isEqualTo("withdrawn:1");

        // 기존 식별정보 보관
        verify(withdrawnUserIdentityRepository)
                .save(any(WithdrawnUserIdentity.class));

        // 기존 식별정보 변경 후 DB 반영
        verify(userRepository).flush();

        // 신규 계정 생성
        verify(userRepository).save(any(User.class));

        // 신규 계정 ID로 토큰 발급
        verify(jwtProvider).generateAccessToken(2L);
        verify(jwtProvider).generateRefreshToken(2L);
    }

    @Test
    @DisplayName("Google 이메일이 없으면 예외가 발생한다")
    void login_withoutEmail_throwsException() {
        String idToken = "fake-id-token";

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo("google-sub-123", null));

        assertThatThrownBy(() ->
                authService.login(new LoginRequest(idToken))
        )
                .isInstanceOf(CustomException.class)
                .hasMessage(ErrorCode.GOOGLE_EMAIL_NOT_FOUND.getMessage());
    }

    @Test
    @DisplayName("Google sub가 없으면 예외가 발생한다")
    void login_withoutGoogleId_throwsException() {
        String idToken = "fake-id-token";

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo(null, "user@korea.ac.kr"));

        assertThatThrownBy(() ->
                authService.login(new LoginRequest(idToken))
        )
                .isInstanceOf(CustomException.class)
                .hasMessage(ErrorCode.INVALID_GOOGLE_TOKEN.getMessage());
    }

    @Test
    @DisplayName("잘못된 Google idToken이면 예외가 발생한다")
    void login_invalidGoogleIdToken_throwsException() {
        String idToken = "invalid-id-token";

        when(googleOAuthClient.getUserInfo(idToken))
                .thenThrow(new CustomException(ErrorCode.INVALID_GOOGLE_TOKEN));

        assertThatThrownBy(() ->
                authService.login(new LoginRequest(idToken))
        )
                .isInstanceOf(CustomException.class)
                .hasMessage(ErrorCode.INVALID_GOOGLE_TOKEN.getMessage());

        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Google OAuth 호출 중 네트워크 오류가 발생하면 예외가 전파된다")
    void login_googleOAuthClientNetworkError_throwsException() {
        String idToken = "fake-id-token";

        when(googleOAuthClient.getUserInfo(idToken))
                .thenThrow(new RuntimeException("Google API network error"));

        assertThatThrownBy(() ->
                authService.login(new LoginRequest(idToken))
        )
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Google API network error");

        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("신규 사용자 저장 중 DB 예외가 발생하면 예외가 전파된다")
    void login_newUserSaveFailed_throwsException() {
        String idToken = "fake-id-token";
        String googleId = "google-sub-123";
        String email = "user@korea.ac.kr";

        when(googleOAuthClient.getUserInfo(idToken))
                .thenReturn(googleUserInfo(googleId, email));

        when(userRepository.findByGoogleId(googleId))
                .thenReturn(Optional.empty());

        when(userRepository.save(any(User.class)))
                .thenThrow(new RuntimeException("DB error"));

        assertThatThrownBy(() ->
                authService.login(new LoginRequest(idToken))
        )
                .isInstanceOf(RuntimeException.class)
                .hasMessage("DB error");

        verifyNoInteractions(refreshTokenRepository);
    }

    private GoogleUserInfo googleUserInfo(
            String googleId,
            String email
    ) {
        return new GoogleUserInfo(
                googleId,
                email,
                true,
                "홍길동",
                null
        );
    }

    private void setId(User user, Long id) throws Exception {
        setField(user, "id", id);
    }

    private void setField(
            Object target,
            String fieldName,
            Object value
    ) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
