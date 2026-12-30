package com.campuspolio.global.claude;

import com.campuspolio.global.claude.dto.ClaudeResponse;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class ClaudeClient {

    // 리뷰 JSON(카테고리 6개, 이슈 목록, 예시 코드)이 3000토큰에서 잘리던 문제로 상한을 올렸다.
    // Lambda(제한 시간 120초)로 옮길 때 RestClient 읽기 타임아웃을 함수 제한보다 짧게 두고,
    // 이 값을 그 시간 안에 생성할 수 있는 크기로 다시 정해야 한다.
    static final int MAX_TOKENS = 8000;

    // Claude 오류 응답 본문은 짧지만, 예상 밖의 큰 본문(HTML 오류 페이지 등)이 로그를 채우지 않게 자른다.
    private static final int ERROR_BODY_LOG_LIMIT = 500;

    private static final String STOP_REASON_END_TURN = "end_turn";

    private static final String STOP_REASON_REFUSAL = "refusal";

    // 출력이 끝까지 생성되지 못해 JSON이 잘렸을 수 있는 종료 사유
    private static final Set<String> TRUNCATED_STOP_REASONS = Set.of(
            "max_tokens",
            "model_context_window_exceeded"
    );

    private final RestClient claudeRestClient;
    private final ObjectMapper objectMapper;

    @Value("${claude.api-key}")
    private String apiKey;

    public String review(
            String prompt
    ) {

        ClaudeResponse claudeResponse = requestReview(prompt);

        validateStopReason(claudeResponse);

        if (claudeResponse.content() == null
                || claudeResponse.content().isEmpty()
                || claudeResponse.content().get(0).text() == null
                || claudeResponse.content().get(0).text().isBlank()) {

            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_EMPTY_RESPONSE
            );
        }

        return claudeResponse.content()
                .get(0)
                .text();
    }

    // end_turn이 아닌 종료 사유를 한곳에서 분류한다.
    // 예외 자체의 경고 로그는 GlobalExceptionHandler가 남기므로, 여기서는 진단 정보만 기록한다.
    private void validateStopReason(
            ClaudeResponse claudeResponse
    ) {

        String stopReason = claudeResponse.stopReason();

        // stop_reason이 없으면 내용 검사로 넘긴다. (Set.of는 contains(null)에서 NPE를 던진다)
        if (stopReason == null) {
            return;
        }

        if (TRUNCATED_STOP_REASONS.contains(stopReason)) {

            log.info(
                    "Claude 리뷰 응답 잘림: stop_reason={}, max_tokens={}, output_tokens={}",
                    stopReason,
                    MAX_TOKENS,
                    outputTokens(claudeResponse)
            );

            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_TRUNCATED
            );
        }

        if (STOP_REASON_REFUSAL.equals(stopReason)) {

            log.info(
                    "Claude 리뷰 거절: output_tokens={}",
                    outputTokens(claudeResponse)
            );

            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_REFUSED
            );
        }

        // stop_sequence, pause_turn 등 분류하지 않은 사유는 내용 검사로 넘기고 기록만 남긴다.
        if (!STOP_REASON_END_TURN.equals(stopReason)) {

            log.debug(
                    "Claude 리뷰 응답 종료 사유(분류 안 함): stop_reason={}",
                    stopReason
            );
        }
    }

    private static Integer outputTokens(
            ClaudeResponse claudeResponse
    ) {

        return claudeResponse.usage() == null
                ? null
                : claudeResponse.usage().outputTokens();
    }

    private ClaudeResponse requestReview(
            String prompt
    ) {

        String response;

        try {

            response =
                    claudeRestClient.post()
                            .uri("/v1/messages")
                            .header("x-api-key", apiKey)
                            .header("anthropic-version", "2023-06-01")
                            .body(
                                    Map.of(
                                            "model",
                                            "claude-sonnet-4-6",
                                            "max_tokens",
                                            MAX_TOKENS,
                                            "messages",
                                            new Object[]{
                                                    Map.of(
                                                            "role",
                                                            "user",
                                                            "content",
                                                            prompt
                                                    )
                                            }
                                    )
                            )
                            .retrieve()
                            .body(String.class);

        } catch (RestClientResponseException e) {

            // Claude가 HTTP 오류로 응답했다. 상태 코드와 오류 본문(error.type, message)을 남긴다.
            // 원인 예외는 CustomException에 담겨 GlobalExceptionHandler 로그에도 남는다.
            log.warn(
                    "Claude API 오류 응답: status={}, body={}",
                    e.getStatusCode().value(),
                    abbreviate(e.getResponseBodyAsString())
            );

            throw new CustomException(
                    isRetryable(e.getStatusCode())
                            ? ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR
                            : ErrorCode.PROJECT_REVIEW_UPSTREAM_REJECTED,
                    e
            );

        } catch (RestClientException e) {

            // 연결·읽기 실패(타임아웃 포함)
            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR,
                    e
            );
        }

        if (response == null || response.isBlank()) {

            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_EMPTY_RESPONSE
            );
        }

        try {

            return objectMapper.readValue(
                    response,
                    ClaudeResponse.class
            );

        } catch (JsonProcessingException e) {

            // 통신은 됐지만 응답 형식이 Messages API 응답이 아니다.
            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_PARSE_ERROR,
                    e
            );
        }
    }

    // 429(요청 한도)와 5xx(529 과부하 포함)는 잠시 뒤 다시 시도하면 될 수 있다.
    private static boolean isRetryable(
            HttpStatusCode status
    ) {

        return status.value() == 429 || status.is5xxServerError();
    }

    private static String abbreviate(
            String body
    ) {

        if (body == null) {
            return null;
        }

        return body.length() <= ERROR_BODY_LOG_LIMIT
                ? body
                : body.substring(0, ERROR_BODY_LOG_LIMIT) + "...";
    }
}
