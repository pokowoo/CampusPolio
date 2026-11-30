
package com.campuspolio.global.security;

import com.campuspolio.domain.user.entity.User;
import com.campuspolio.domain.user.repository.UserRepository;
import com.campuspolio.global.exception.ErrorCode;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String ACCESS_TOKEN_COOKIE = "accessToken";
    public static final String AUTH_ERROR_CODE_ATTRIBUTE = "AUTH_ERROR_CODE";

    private final JwtProvider jwtProvider;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        // 이미 인증된 요청이라면 추가 검증하지 않음
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = resolveToken(request);

        // Access Token 쿠키가 없는 경우
        if (token == null) {
            request.setAttribute(
                    AUTH_ERROR_CODE_ATTRIBUTE,
                    ErrorCode.AUTH_REQUIRED
            );

            filterChain.doFilter(request, response);
            return;
        }

        // Access Token 유효성 검증
        JwtProvider.AccessTokenValidationResult validationResult =
                jwtProvider.validateAccessTokenResult(token);

        // 토큰 만료
        if (validationResult == JwtProvider.AccessTokenValidationResult.EXPIRED) {
            request.setAttribute(
                    AUTH_ERROR_CODE_ATTRIBUTE,
                    ErrorCode.ACCESS_TOKEN_EXPIRED
            );

            filterChain.doFilter(request, response);
            return;
        }

        // 위조, 서명 오류, 형식 오류, 토큰 종류 불일치
        if (validationResult == JwtProvider.AccessTokenValidationResult.INVALID) {
            request.setAttribute(
                    AUTH_ERROR_CODE_ATTRIBUTE,
                    ErrorCode.ACCESS_TOKEN_INVALID
            );

            filterChain.doFilter(request, response);
            return;
        }

        try {
            Long userId = jwtProvider.getUserId(token);

            User user = userRepository.findById(userId)
                    .orElse(null);

            if (user == null || !user.isActive()) {
                request.setAttribute(
                        AUTH_ERROR_CODE_ATTRIBUTE,
                        ErrorCode.AUTH_REQUIRED
                );
            } else {
                Authentication authentication =
                        new UsernamePasswordAuthenticationToken(
                                userId,
                                null,
                                List.of()
                        );

                ((UsernamePasswordAuthenticationToken) authentication)
                        .setDetails(
                                new WebAuthenticationDetailsSource()
                                        .buildDetails(request)
                        );

                SecurityContextHolder.getContext()
                        .setAuthentication(authentication);
            }

        } catch (JwtException | IllegalArgumentException e) {
            SecurityContextHolder.clearContext();

            request.setAttribute(
                    AUTH_ERROR_CODE_ATTRIBUTE,
                    ErrorCode.ACCESS_TOKEN_INVALID
            );
        }

        filterChain.doFilter(request, response);
    }

    // Cookie에서 Access Token 추출
    private String resolveToken(HttpServletRequest request) {

        Cookie[] cookies = request.getCookies();

        if (cookies == null) {
            return null;
        }

        for (Cookie cookie : cookies) {
            if (ACCESS_TOKEN_COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }

        return null;
    }
}
