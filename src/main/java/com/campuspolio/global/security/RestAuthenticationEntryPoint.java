
package com.campuspolio.global.security;

import com.campuspolio.global.exception.ErrorCode;
import com.campuspolio.global.response.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException, ServletException {

        Object errorAttribute = request.getAttribute(
                JwtAuthenticationFilter.AUTH_ERROR_CODE_ATTRIBUTE
        );

        ErrorCode errorCode = errorAttribute instanceof ErrorCode
                ? (ErrorCode) errorAttribute
                : ErrorCode.UNAUTHORIZED;

        response.setStatus(errorCode.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        ErrorResponse errorResponse = new ErrorResponse(
                false,
                errorCode.name(),
                errorCode.getMessage()
        );

        objectMapper.writeValue(response.getWriter(), errorResponse);
    }
}
