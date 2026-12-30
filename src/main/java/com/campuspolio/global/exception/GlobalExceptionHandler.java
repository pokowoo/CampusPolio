
package com.campuspolio.global.exception;

import com.campuspolio.global.response.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(CustomException.class)
    public ResponseEntity<ErrorResponse> handleCustomException(
            CustomException e
    ) {
        ErrorCode errorCode = e.getErrorCode();

        // 5xx(서버·외부 의존성 장애)는 ERROR로 남겨 오류 알람에 잡히게 하고,
        // 4xx(사용자 요청 문제)는 WARN으로 둔다.
        if (errorCode.getStatus().is5xxServerError()) {

            log.error(
                    "CustomException 발생: code={}, message={}",
                    errorCode.name(),
                    errorCode.getMessage(),
                    e
            );

        } else {

            log.warn(
                    "CustomException 발생: code={}, message={}",
                    errorCode.name(),
                    errorCode.getMessage(),
                    e
            );
        }

        return toResponse(errorCode);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationException(
            MethodArgumentNotValidException e
    ) {
        String message = e.getBindingResult()
                .getAllErrors()
                .stream()
                .findFirst()
                .map(error -> error.getDefaultMessage())
                .orElse("요청 값이 올바르지 않습니다.");

        log.warn("Validation error: {}", message);

        return ResponseEntity
                .badRequest()
                .body(new ErrorResponse(
                        false,
                        "VALIDATION_ERROR",
                        message
                ));
    }

    /**
     * JSON 파싱 오류 및 요청 본문 읽기 실패
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleHttpMessageNotReadable(
            HttpMessageNotReadableException e
    ) {
        log.warn("잘못된 요청 본문: {}", e.getMessage());

        return toResponse(ErrorCode.REQUEST_BODY_INVALID);
    }

    /**
     * 업로드 용량 초과
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(
            MaxUploadSizeExceededException e
    ) {
        log.warn("Upload size exceeded: {}", e.getMessage());

        return toResponse(ErrorCode.FILE_SIZE_EXCEEDED);
    }

    /**
     * 잘못된 파라미터 타입 및 누락된 파라미터
     */
    @ExceptionHandler({
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class
    })
    public ResponseEntity<ErrorResponse> handleBadRequest(
            Exception e
    ) {
        log.warn("Bad request: {}", e.getMessage());

        return toResponse(ErrorCode.INVALID_REQUEST);
    }

    /**
     * 존재하지 않는 리소스
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(
            NoResourceFoundException e
    ) {
        log.warn("No resource: {}", e.getResourcePath());

        return toResponse(ErrorCode.NOT_FOUND);
    }

    /**
     * 공통 ErrorResponse 생성
     */
    private ResponseEntity<ErrorResponse> toResponse(
            ErrorCode errorCode
    ) {
        return ResponseEntity
                .status(errorCode.getStatus())
                .body(new ErrorResponse(
                        false,
                        errorCode.name(),
                        errorCode.getMessage()
                ));
    }

    /**
     * 예상하지 못한 서버 예외
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleException(
            Exception e
    ) {
        log.error("Unhandled Exception occurred", e);

        return toResponse(ErrorCode.INTERNAL_SERVER_ERROR);
    }
}
