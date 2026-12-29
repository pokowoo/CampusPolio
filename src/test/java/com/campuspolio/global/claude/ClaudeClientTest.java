package com.campuspolio.global.claude;

import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ClaudeClientTest {

    private static final String BASE_URL = "https://api.anthropic.com";

    private MockRestServiceServer server;
    private ClaudeClient claudeClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();

        // Spring Boot 기본 ObjectMapper처럼 모르는 필드(model, usage 등)는 무시한다.
        ObjectMapper objectMapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

        claudeClient = new ClaudeClient(builder.build(), objectMapper);
        ReflectionTestUtils.setField(claudeClient, "apiKey", "test-key");
    }

    @Test
    void review_endTurn_returnsTextAndSendsRaisedMaxTokens() {
        server.expect(requestTo(BASE_URL + "/v1/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-api-key", "test-key"))
                .andExpect(jsonPath("$.max_tokens").value(ClaudeClient.MAX_TOKENS))
                .andRespond(withSuccess(
                        response("end_turn", "{\"totalScore\": 80}"),
                        MediaType.APPLICATION_JSON
                ));

        String result = claudeClient.review("prompt");

        assertThat(result).isEqualTo("{\"totalScore\": 80}");
        assertThat(ClaudeClient.MAX_TOKENS).isEqualTo(8000);
        server.verify();
    }

    @Test
    void review_stopReasonMaxTokens_throwsTruncated() {
        server.expect(requestTo(BASE_URL + "/v1/messages"))
                .andRespond(withSuccess(
                        response("max_tokens", "{\"totalScore\": 80, \"summary\": \"잘린"),
                        MediaType.APPLICATION_JSON
                ));

        assertThatThrownBy(() -> claudeClient.review("prompt"))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PROJECT_REVIEW_TRUNCATED));
    }

    @Test
    void review_serverError_throwsRuntimeException() {
        server.expect(requestTo(BASE_URL + "/v1/messages"))
                .andRespond(withServerError());

        assertThatThrownBy(() -> claudeClient.review("prompt"))
                .isInstanceOf(RuntimeException.class)
                .isNotInstanceOf(CustomException.class)
                .hasMessage("Claude 리뷰 생성 실패");
    }

    private static String response(String stopReason, String text) {
        String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"");
        return """
                {
                  "id": "msg_test",
                  "type": "message",
                  "role": "assistant",
                  "model": "claude-sonnet-4-6",
                  "content": [{"type": "text", "text": "%s"}],
                  "stop_reason": "%s",
                  "usage": {"input_tokens": 10, "output_tokens": 20}
                }
                """.formatted(escaped, stopReason);
    }
}
