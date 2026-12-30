
package com.campuspolio.domain.profile.controller;

import com.campuspolio.domain.profile.dto.ProfileCreateRequest;
import com.campuspolio.domain.profile.dto.ProfileCreateResponse;
import com.campuspolio.domain.profile.dto.ProfileResponse;
import com.campuspolio.domain.profile.dto.ProfileUpdateRequest;
import com.campuspolio.domain.profile.dto.ProfileUpdateResponse;
import com.campuspolio.domain.profile.service.ProfileService;
import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.config.SecurityConfig;
import com.campuspolio.global.config.WebConfig;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.campuspolio.global.exception.GlobalExceptionHandler;
import com.campuspolio.global.security.AuthenticatedUserArgumentResolver;
import com.campuspolio.global.security.JwtAuthenticationFilter;
import com.campuspolio.global.security.JwtProvider;
import com.campuspolio.global.security.RestAuthenticationEntryPoint;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ProfileController.class)
@AutoConfigureMockMvc
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        WebConfig.class,
        AuthenticatedUserArgumentResolver.class,
        GlobalExceptionHandler.class
})
class ProfileControllerTest {

    private static final String VALID_ACCESS_TOKEN = "valid-access-token";
    private static final Long USER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ProfileService profileService;

    @MockitoBean
    private JwtProvider jwtProvider;

    // JwtAuthenticationFilter가 탈퇴 사용자 확인에 UserRepository를 쓴다.
    @MockitoBean
    private UserRepository userRepository;

    /**
     * JWT 인증 쿠키 생성
     *
     * 실제 JwtAuthenticationFilter를 실행하고
     * JwtProvider의 토큰 검증 결과와 사용자 조회만 Mock 처리한다.
     */
    private Cookie validAccessToken(Long userId) {

        stubValidToken(userId);

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(
                        User.createGoogleUser("user@test.com", "google-id")
                ));

        return new Cookie("accessToken", VALID_ACCESS_TOKEN);
    }

    // 토큰 검증만 통과시키고, 사용자 조회 결과는 각 테스트가 정한다.
    private void stubValidToken(Long userId) {

        when(jwtProvider.validateAccessTokenResult(VALID_ACCESS_TOKEN))
                .thenReturn(JwtProvider.AccessTokenValidationResult.VALID);

        when(jwtProvider.getUserId(VALID_ACCESS_TOKEN))
                .thenReturn(userId);
    }

    /**
     * 프로필 수정 요청 JSON
     */
    private String updateProfileJson() {
        return """
                {
                  "name": "홍길동",
                  "nickname": "길동이",
                  "bio": "백엔드 개발 및 AI 프로젝트를 진행합니다.",
                  "major": "컴퓨터공학과",
                  "grade": 4,
                  "profileImage": "https://s3.amazonaws.com/profile.png"
                }
                """;
    }

    // ==========================================
    // GET /api/profile
    // ==========================================

    @Test
    @DisplayName("유효한 JWT가 있으면 내 프로필을 조회한다")
    void getMyProfile_withValidJwt_success() throws Exception {

        when(profileService.getMyProfile(USER_ID))
                .thenReturn(new ProfileResponse(
                        10L,
                        USER_ID,
                        "홍길동",
                        "길동이",
                        "백엔드 개발자",
                        "컴퓨터공학과",
                        4,
                        "https://s3.amazonaws.com/profile.png"
                ));

        mockMvc.perform(get("/api/profile")
                        .cookie(validAccessToken(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.profileId").value(10))
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.name").value("홍길동"))
                .andExpect(jsonPath("$.data.nickname").value("길동이"))
                .andExpect(jsonPath("$.data.bio").value("백엔드 개발자"))
                .andExpect(jsonPath("$.data.major").value("컴퓨터공학과"))
                .andExpect(jsonPath("$.data.grade").value(4))
                .andExpect(jsonPath("$.data.profileImage")
                        .value("https://s3.amazonaws.com/profile.png"));
    }

    @Test
    @DisplayName("JWT 쿠키가 없으면 프로필 조회 시 401을 반환한다")
    void getMyProfile_withoutJwt_returnsUnauthorized() throws Exception {

        mockMvc.perform(get("/api/profile"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("유효하지 않은 JWT이면 프로필 조회 시 401을 반환한다")
    void getMyProfile_withInvalidJwt_returnsUnauthorized() throws Exception {

        String invalidToken = "invalid-token";

        when(jwtProvider.validateAccessTokenResult(invalidToken))
                .thenReturn(JwtProvider.AccessTokenValidationResult.INVALID);

        mockMvc.perform(get("/api/profile")
                        .cookie(new Cookie("accessToken", invalidToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("ACCESS_TOKEN_INVALID"));
    }

    @Test
    @DisplayName("토큰은 유효하지만 사용자가 DB에 없으면 필터에서 401 AUTH_REQUIRED를 반환한다")
    void getMyProfile_userMissingInDb_returnsUnauthorized() throws Exception {

        stubValidToken(999L);
        when(userRepository.findById(999L))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/api/profile")
                        .cookie(new Cookie("accessToken", VALID_ACCESS_TOKEN)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));

        verifyNoInteractions(profileService);
    }

    @Test
    @DisplayName("탈퇴한 사용자의 토큰이면 필터에서 401 AUTH_REQUIRED를 반환한다")
    void getMyProfile_withdrawnUser_returnsUnauthorized() throws Exception {

        User withdrawnUser = User.createGoogleUser("withdrawn@test.com", "withdrawn-google-id");
        withdrawnUser.withdraw();

        stubValidToken(USER_ID);
        when(userRepository.findById(USER_ID))
                .thenReturn(Optional.of(withdrawnUser));

        mockMvc.perform(get("/api/profile")
                        .cookie(new Cookie("accessToken", VALID_ACCESS_TOKEN)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));

        verifyNoInteractions(profileService);
    }

    /**
     * 필터가 사용자를 확인한 뒤 서비스가 조회하기 전에 사용자가 삭제되는 경합 상황.
     * 정상 경로에서 없는 사용자는 위 테스트처럼 필터에서 401로 끝나고, 이 404는 경합 방어용이다.
     */
    @Test
    @DisplayName("인증 뒤 서비스 단계에서 사용자를 찾지 못하면(경합) 프로필 조회 시 404를 반환한다")
    void getMyProfile_userNotFound_returnsNotFound() throws Exception {

        when(profileService.getMyProfile(999L))
                .thenThrow(new CustomException(ErrorCode.USER_NOT_FOUND));

        mockMvc.perform(get("/api/profile")
                        .cookie(validAccessToken(999L)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message")
                        .value(ErrorCode.USER_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("프로필 조회 시 프로필이 없으면 404를 반환한다")
    void getMyProfile_profileNotFound_returnsNotFound() throws Exception {

        when(profileService.getMyProfile(USER_ID))
                .thenThrow(new CustomException(ErrorCode.PROFILE_NOT_FOUND));

        mockMvc.perform(get("/api/profile")
                        .cookie(validAccessToken(USER_ID)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message")
                        .value(ErrorCode.PROFILE_NOT_FOUND.getMessage()));
    }

    // ==========================================
    // POST /api/profile
    // ==========================================

    @Test
    @DisplayName("JWT 쿠키가 없으면 프로필 생성 시 401을 반환한다")
    void createProfile_withoutJwt_returnsUnauthorized() throws Exception {

        mockMvc.perform(post("/api/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "길동이",
                                  "bio": "백엔드 개발자"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("유효한 JWT가 있으면 프로필을 생성한다")
    void createProfile_withValidJwt_success() throws Exception {

        when(profileService.createProfile(
                eq(USER_ID),
                any(ProfileCreateRequest.class)
        )).thenReturn(new ProfileCreateResponse(
                10L,
                "프로필 생성 완료"
        ));

        mockMvc.perform(post("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "길동이",
                                  "bio": "백엔드 개발자"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.profileId").value(10))
                .andExpect(jsonPath("$.data.message").value("프로필 생성 완료"));
    }

    @Test
    @DisplayName("nickname이 누락되면 프로필 생성 시 400을 반환한다")
    void createProfile_missingNickname_returnsBadRequest() throws Exception {

        mockMvc.perform(post("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bio": "백엔드 개발자"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("닉네임이 비어 있으면 프로필 생성 시 400을 반환한다")
    void createProfile_blankNickname_returnsBadRequest() throws Exception {

        mockMvc.perform(post("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "",
                                  "bio": "백엔드 개발자"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("nickname이 최대 길이를 초과하면 프로필 생성 시 400을 반환한다")
    void createProfile_tooLongNickname_returnsBadRequest() throws Exception {

        String longNickname = "가".repeat(31);

        mockMvc.perform(post("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "%s",
                                  "bio": "백엔드 개발자"
                                }
                                """.formatted(longNickname)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("bio가 최대 길이를 초과하면 프로필 생성 시 400을 반환한다")
    void createProfile_tooLongBio_returnsBadRequest() throws Exception {

        String longBio = "a".repeat(501);

        mockMvc.perform(post("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "길동이",
                                  "bio": "%s"
                                }
                                """.formatted(longBio)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("이미 프로필이 있으면 프로필 생성 시 409를 반환한다")
    void createProfile_alreadyExists_returnsConflict() throws Exception {

        when(profileService.createProfile(
                eq(USER_ID),
                any(ProfileCreateRequest.class)
        )).thenThrow(new CustomException(ErrorCode.PROFILE_ALREADY_EXISTS));

        mockMvc.perform(post("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "길동이",
                                  "bio": "백엔드 개발자"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message")
                        .value(ErrorCode.PROFILE_ALREADY_EXISTS.getMessage()));
    }

    // ==========================================
    // PATCH /api/profile
    // ==========================================

    @Test
    @DisplayName("유효한 JWT가 있으면 프로필을 수정한다")
    void updateProfile_withValidJwt_success() throws Exception {

        LocalDateTime updatedAt = LocalDateTime.of(2026, 5, 5, 14, 0);

        when(profileService.updateProfile(
                eq(USER_ID),
                any(ProfileUpdateRequest.class)
        )).thenReturn(new ProfileUpdateResponse(
                USER_ID,
                updatedAt,
                "프로필 수정 완료"
        ));

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateProfileJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.message").value("프로필 수정 완료"));
    }

    @Test
    @DisplayName("JWT 쿠키가 없으면 프로필 수정 시 401을 반환한다")
    void updateProfile_withoutJwt_returnsUnauthorized() throws Exception {

        mockMvc.perform(patch("/api/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateProfileJson()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("grade가 음수이면 프로필 수정 시 400을 반환한다")
    void updateProfile_negativeGrade_returnsBadRequest() throws Exception {

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "홍길동",
                                  "nickname": "길동이",
                                  "bio": "백엔드 개발자",
                                  "major": "컴퓨터공학과",
                                  "grade": -1,
                                  "profileImage": "https://s3.amazonaws.com/profile.png"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("nickname이 최대 길이를 초과하면 프로필 수정 시 400을 반환한다")
    void updateProfile_tooLongNickname_returnsBadRequest() throws Exception {

        String longNickname = "가".repeat(31);

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "홍길동",
                                  "nickname": "%s",
                                  "bio": "백엔드 개발자",
                                  "major": "컴퓨터공학과",
                                  "grade": 4,
                                  "profileImage": "https://s3.amazonaws.com/profile.png"
                                }
                                """.formatted(longNickname)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("bio가 최대 길이를 초과하면 프로필 수정 시 400을 반환한다")
    void updateProfile_tooLongBio_returnsBadRequest() throws Exception {

        String longBio = "a".repeat(501);

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "홍길동",
                                  "nickname": "길동이",
                                  "bio": "%s",
                                  "major": "컴퓨터공학과",
                                  "grade": 4,
                                  "profileImage": "https://s3.amazonaws.com/profile.png"
                                }
                                """.formatted(longBio)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    // 필터 확인 뒤 사용자가 삭제되는 경합 방어용 테스트 (getMyProfile_userNotFound_returnsNotFound 참고)
    @Test
    @DisplayName("인증 뒤 서비스 단계에서 사용자를 찾지 못하면(경합) 프로필 수정 시 404를 반환한다")
    void updateProfile_userNotFound_returnsNotFound() throws Exception {

        when(profileService.updateProfile(
                eq(999L),
                any(ProfileUpdateRequest.class)
        )).thenThrow(new CustomException(ErrorCode.USER_NOT_FOUND));

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(999L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateProfileJson()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message")
                        .value(ErrorCode.USER_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("프로필 수정 시 프로필이 없으면 404를 반환한다")
    void updateProfile_profileNotFound_returnsNotFound() throws Exception {

        when(profileService.updateProfile(
                eq(USER_ID),
                any(ProfileUpdateRequest.class)
        )).thenThrow(new CustomException(ErrorCode.PROFILE_NOT_FOUND));

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateProfileJson()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message")
                        .value(ErrorCode.PROFILE_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("name이 최대 길이를 초과하면 프로필 수정 시 400을 반환한다")
    void updateProfile_tooLongName_returnsBadRequest() throws Exception {

        String longName = "가".repeat(31);

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s"
                                }
                                """.formatted(longName)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("major가 최대 길이를 초과하면 프로필 수정 시 400을 반환한다")
    void updateProfile_tooLongMajor_returnsBadRequest() throws Exception {

        String longMajor = "가".repeat(51);

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "major": "%s"
                                }
                                """.formatted(longMajor)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("grade가 6을 초과하면 프로필 수정 시 400을 반환한다")
    void updateProfile_exceedGrade_returnsBadRequest() throws Exception {

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "grade": 7
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("nickname이 공백만 포함하면 프로필 수정 시 400을 반환한다")
    void updateProfile_blankNickname_returnsBadRequest() throws Exception {

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "   "
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("잘못된 profileImage URL이면 프로필 수정 시 400을 반환한다")
    void updateProfile_invalidProfileImage_returnsBadRequest() throws Exception {

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "profileImage": "not-a-valid-url"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("일부 필드만 전달해도 프로필 수정에 성공한다")
    void updateProfile_partialRequest_success() throws Exception {

        LocalDateTime updatedAt = LocalDateTime.of(2026, 11, 23, 14, 0);

        when(profileService.updateProfile(
                eq(USER_ID),
                any(ProfileUpdateRequest.class)
        )).thenReturn(new ProfileUpdateResponse(
                USER_ID,
                updatedAt,
                "프로필 수정 완료"
        ));

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "새닉네임"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.message").value("프로필 수정 완료"));
    }

    @Test
    @DisplayName("nickname을 생략하고 bio만 전달해도 프로필 수정에 성공한다")
    void updateProfile_withoutNickname_success() throws Exception {

        LocalDateTime updatedAt = LocalDateTime.of(2026, 11, 23, 14, 0);

        when(profileService.updateProfile(
                eq(USER_ID),
                any(ProfileUpdateRequest.class)
        )).thenReturn(new ProfileUpdateResponse(
                USER_ID,
                updatedAt,
                "프로필 수정 완료"
        ));

        mockMvc.perform(patch("/api/profile")
                        .cookie(validAccessToken(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {
                              "bio": "새로운 자기소개"
                            }
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }


}
