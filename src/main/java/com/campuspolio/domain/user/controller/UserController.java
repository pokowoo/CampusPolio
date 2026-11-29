
package com.campuspolio.domain.user.controller;

import com.campuspolio.domain.user.dto.UserMeResponse;
import com.campuspolio.domain.user.service.UserService;
import com.campuspolio.global.response.ApiResponse;
import com.campuspolio.global.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@Tag(name = "User", description = "사용자 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    @GetMapping("/me")
    @Operation(
            summary = "내 정보 조회",
            description = "JWT 인증을 통해 내 정보를 조회합니다."
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "내 정보 조회 성공"
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "인증 실패"
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "404",
            description = "사용자 없음"
    )
    public ApiResponse<UserMeResponse> getMe(
            @AuthenticatedUser Long userId
    ) {
        UserMeResponse response = userService.getMe(userId);
        return ApiResponse.success(response);
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "회원 탈퇴",
            description = "사용자를 Soft Delete 처리하고 Refresh Token을 폐기한 뒤 JWT 쿠키를 삭제합니다."
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "204",
            description = "회원 탈퇴 성공"
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "인증 실패"
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "404",
            description = "사용자 없음"
    )
    public void withdraw(
            @AuthenticatedUser Long userId,
            HttpServletResponse response
    ) {
        // 1. 회원 탈퇴 및 Refresh Token 전체 폐기
        userService.withdraw(userId);

        // 2. Access Token 쿠키 삭제
        response.addHeader(
                "Set-Cookie",
                deleteCookie("accessToken").toString()
        );

        // 3. Refresh Token 쿠키 삭제
        response.addHeader(
                "Set-Cookie",
                deleteCookie("refreshToken").toString()
        );
    }

    private ResponseCookie deleteCookie(String name) {
        return ResponseCookie.from(name, "")
                .httpOnly(true)
                .secure(true)
                .sameSite("None")
                .path("/")
                .maxAge(0)
                .build();
    }
}
