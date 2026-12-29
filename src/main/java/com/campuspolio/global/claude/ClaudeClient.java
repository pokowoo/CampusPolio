package com.campuspolio.global.claude;

import com.campuspolio.global.claude.dto.ClaudeResponse;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class ClaudeClient {

    // 리뷰 JSON(카테고리 6개, 이슈 목록, 예시 코드)이 3000토큰에서 잘리던 문제로 상한을 올린다.
    static final int MAX_TOKENS = 8000;

    private static final String STOP_REASON_MAX_TOKENS = "max_tokens";

    private final RestClient claudeRestClient;
    private final ObjectMapper objectMapper;

    @Value("${claude.api-key}")
    private String apiKey;

    public String review(
            String prompt
    ) {

        ClaudeResponse claudeResponse = requestReview(prompt);

        // 출력 상한에 걸려 잘린 응답은 JSON 파싱 실패와 구분해 알린다.
        if (STOP_REASON_MAX_TOKENS.equals(claudeResponse.stopReason())) {

            log.warn(
                    "Claude 리뷰 응답이 max_tokens({})에 걸려 잘림",
                    MAX_TOKENS
            );

            throw new CustomException(
                    ErrorCode.PROJECT_REVIEW_TRUNCATED
            );
        }

        if (claudeResponse.content() == null
                || claudeResponse.content().isEmpty()) {

            throw new RuntimeException(
                    "Claude 리뷰 응답에 내용이 없습니다."
            );
        }

        return claudeResponse.content()
                .get(0)
                .text();
    }

    private ClaudeResponse requestReview(
            String prompt
    ) {

        try {

            String response =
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

            return objectMapper.readValue(
                    response,
                    ClaudeResponse.class
            );

        } catch (Exception e) {

            throw new RuntimeException(
                    "Claude 리뷰 생성 실패",
                    e
            );
        }
    }
}
