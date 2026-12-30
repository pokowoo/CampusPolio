package com.campuspolio.global.claude;

import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withTooManyRequests;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

class ClaudeClientTest {

    private static final String BASE_URL = "https://api.anthropic.com";
    private static final String MESSAGES_URL = BASE_URL + "/v1/messages";

    private MockRestServiceServer server;
    private ClaudeClient claudeClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();

        // Spring Boot가 만드는 ObjectMapper와 같은 기본값(모르는 필드 무시 등)을 쓴다.
        claudeClient = new ClaudeClient(
                builder.build(),
                Jackson2ObjectMapperBuilder.json().build()
        );
        ReflectionTestUtils.setField(claudeClient, "apiKey", "test-key");
    }

    @Test
    @DisplayName("정상 종료(end_turn) 응답이면 텍스트를 돌려주고, 요청에 올린 max_tokens를 보낸다")
    void review_endTurn_returnsTextAndSendsRaisedMaxTokens() {
        server.expect(requestTo(MESSAGES_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-api-key", "test-key"))
                .andExpect(jsonPath("$.max_tokens").value(ClaudeClient.MAX_TOKENS))
                .andRespond(success(response("\"end_turn\"", textContent("{\"totalScore\": 80}"))));

        String result = claudeClient.review("prompt");

        assertThat(result).isEqualTo("{\"totalScore\": 80}");
        assertThat(ClaudeClient.MAX_TOKENS).isEqualTo(8000);
        server.verify();
    }

    @Test
    @DisplayName("stop_reason이 없는 응답도 내용이 있으면 텍스트를 돌려준다")
    void review_nullStopReason_returnsText() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("null", textContent("{\"totalScore\": 70}"))));

        assertThat(claudeClient.review("prompt")).isEqualTo("{\"totalScore\": 70}");
        server.verify();
    }

    @Test
    @DisplayName("max_tokens로 끝난 응답은 PROJECT_REVIEW_TRUNCATED로 구분한다")
    void review_stopReasonMaxTokens_throwsTruncated() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"max_tokens\"", textContent("{\"totalScore\": 80, \"summary\": \"잘린"))));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_TRUNCATED);
        server.verify();
    }

    @Test
    @DisplayName("컨텍스트 창 초과로 끝난 응답도 PROJECT_REVIEW_TRUNCATED로 구분한다")
    void review_stopReasonContextWindowExceeded_throwsTruncated() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"model_context_window_exceeded\"", textContent("{\"totalScore\""))));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_TRUNCATED);
        server.verify();
    }

    @Test
    @DisplayName("거절(refusal) 응답은 PROJECT_REVIEW_REFUSED로 구분한다")
    void review_stopReasonRefusal_throwsRefused() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"refusal\"", "[]")));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_REFUSED);
        server.verify();
    }

    @Test
    @DisplayName("정상 종료지만 내용이 비어 있으면 PROJECT_REVIEW_EMPTY_RESPONSE로 구분한다")
    void review_emptyContent_throwsEmptyResponse() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"end_turn\"", "[]")));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_EMPTY_RESPONSE);
        server.verify();
    }

    @Test
    @DisplayName("텍스트가 공백뿐이면 PROJECT_REVIEW_EMPTY_RESPONSE로 구분한다")
    void review_blankText_throwsEmptyResponse() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"end_turn\"", "[{\"type\": \"text\", \"text\": \"  \\n\\t \"}]")));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_EMPTY_RESPONSE);
        server.verify();
    }

    @Test
    @DisplayName("텍스트가 null이면 PROJECT_REVIEW_EMPTY_RESPONSE로 구분한다")
    void review_nullText_throwsEmptyResponse() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"end_turn\"", "[{\"type\": \"text\", \"text\": null}]")));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_EMPTY_RESPONSE);
        server.verify();
    }

    @Test
    @DisplayName("응답 본문이 비어 있으면 PROJECT_REVIEW_EMPTY_RESPONSE로 구분한다")
    void review_emptyBody_throwsEmptyResponse() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(""));

        assertErrorCode(ErrorCode.PROJECT_REVIEW_EMPTY_RESPONSE);
        server.verify();
    }

    @Test
    @DisplayName("분류하지 않은 종료 사유(stop_sequence)도 내용이 있으면 텍스트를 돌려준다")
    void review_unclassifiedStopReason_returnsText() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success(response("\"stop_sequence\"", textContent("{\"totalScore\": 60}"))));

        assertThat(claudeClient.review("prompt")).isEqualTo("{\"totalScore\": 60}");
        server.verify();
    }

    @Test
    @DisplayName("Claude 서버 오류(5xx)는 PROJECT_REVIEW_UPSTREAM_ERROR로 던진다")
    void review_serverError_throwsUpstreamError() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withServerError());

        assertHttpError(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR);
        server.verify();
    }

    @Test
    @DisplayName("요청 한도 초과(429)도 PROJECT_REVIEW_UPSTREAM_ERROR로 던진다")
    void review_tooManyRequests_throwsUpstreamError() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withTooManyRequests());

        assertHttpError(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR);
        server.verify();
    }

    @Test
    @DisplayName("Claude 과부하(529)도 PROJECT_REVIEW_UPSTREAM_ERROR로 던진다")
    void review_overloaded_throwsUpstreamError() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(errorResponse(529, "overloaded_error", "Overloaded"));

        assertHttpError(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR);
        server.verify();
    }

    @Test
    @DisplayName("API 키 오류(401)는 다시 시도해도 안 되므로 PROJECT_REVIEW_UPSTREAM_REJECTED로 던진다")
    void review_unauthorized_throwsUpstreamRejected() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withUnauthorizedRequest());

        assertHttpError(ErrorCode.PROJECT_REVIEW_UPSTREAM_REJECTED);
        server.verify();
    }

    @Test
    @DisplayName("프롬프트 초과가 아닌 잘못된 요청(400)은 PROJECT_REVIEW_UPSTREAM_REJECTED로 던진다")
    void review_badRequest_throwsUpstreamRejected() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(errorResponse(400, "invalid_request_error", "messages: field required"));

        assertHttpError(ErrorCode.PROJECT_REVIEW_UPSTREAM_REJECTED);
        server.verify();
    }

    @Test
    @DisplayName("프롬프트가 컨텍스트 창을 넘은 400은 PROJECT_REVIEW_INPUT_TOO_LARGE로 던진다")
    void review_promptTooLong_throwsInputTooLarge() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(errorResponse(400, "invalid_request_error",
                        "prompt is too long: 250000 tokens > 200000 maximum"));

        assertHttpError(ErrorCode.PROJECT_REVIEW_INPUT_TOO_LARGE);
        server.verify();
    }

    @Test
    @DisplayName("프롬프트 초과 문구는 대소문자를 가리지 않고 PROJECT_REVIEW_INPUT_TOO_LARGE로 던진다")
    void review_promptTooLongMixedCase_throwsInputTooLarge() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(errorResponse(400, "invalid_request_error",
                        "Prompt Is Too Long: 250000 tokens > 200000 maximum"));

        assertHttpError(ErrorCode.PROJECT_REVIEW_INPUT_TOO_LARGE);
        server.verify();
    }

    @Test
    @DisplayName("본문이 빈 400은 PROJECT_REVIEW_UPSTREAM_REJECTED로 던진다")
    void review_badRequestEmptyBody_throwsUpstreamRejected() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withStatus(HttpStatusCode.valueOf(400)));

        assertHttpError(ErrorCode.PROJECT_REVIEW_UPSTREAM_REJECTED);
        server.verify();
    }

    @Test
    @DisplayName("요청 크기 초과(413)도 PROJECT_REVIEW_INPUT_TOO_LARGE로 던진다")
    void review_requestTooLarge_throwsInputTooLarge() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(errorResponse(413, "request_too_large", "Request exceeds the maximum allowed number of bytes."));

        assertHttpError(ErrorCode.PROJECT_REVIEW_INPUT_TOO_LARGE);
        server.verify();
    }

    @Test
    @DisplayName("HTTP 오류 본문은 잘라서 warn 로그 한 줄에만 남기고 예외에는 담지 않는다")
    void review_httpError_logsAbbreviatedBodyOnly() {
        String longMessage = "x".repeat(ClaudeClient.ERROR_BODY_LOG_LIMIT * 2);
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(errorResponse(500, "api_error", longMessage)
                        .header("request-id", "req_test_123"));

        Logger logger = (Logger) LoggerFactory.getLogger(ClaudeClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatThrownBy(() -> claudeClient.review("prompt"))
                    .isInstanceOf(CustomException.class)
                    .hasNoCause()
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(longMessage));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage())
                            .contains("code=PROJECT_REVIEW_UPSTREAM_ERROR")
                            .contains("status=500")
                            .contains("request-id=req_test_123")
                            .contains("...")
                            .doesNotContain(longMessage);
                });
        server.verify();
    }

    @Test
    @DisplayName("연결·읽기 실패도 PROJECT_REVIEW_UPSTREAM_ERROR로 던진다")
    void review_ioFailure_throwsUpstreamError() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withException(new SocketTimeoutException("read timed out")));

        assertUpstreamError(ResourceAccessException.class);
        server.verify();
    }

    @Test
    @DisplayName("응답이 Messages API 형식의 JSON이 아니면 PROJECT_REVIEW_PARSE_ERROR로 던진다")
    void review_malformedBody_throwsParseError() {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(success("<html>bad gateway</html>"));

        assertErrorCodeWithCause(ErrorCode.PROJECT_REVIEW_PARSE_ERROR, JsonProcessingException.class);
        server.verify();
    }

    private void assertUpstreamError(Class<? extends Throwable> expectedCause) {
        assertErrorCodeWithCause(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR, expectedCause);
    }

    // HTTP 오류는 본문 전체가 담긴 Spring 예외를 원인으로 넘기지 않는다.
    private void assertHttpError(ErrorCode expected) {
        assertThatThrownBy(() -> claudeClient.review("prompt"))
                .isInstanceOf(CustomException.class)
                .hasNoCause()
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(expected));
    }

    private static DefaultResponseCreator errorResponse(
            int status, String errorType, String message) {
        return withStatus(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"type\": \"error\", \"error\": {\"type\": \"%s\", \"message\": \"%s\"}}"
                        .formatted(errorType, message));
    }

    private void assertErrorCodeWithCause(ErrorCode expected, Class<? extends Throwable> expectedCause) {
        assertThatThrownBy(() -> claudeClient.review("prompt"))
                .isInstanceOf(CustomException.class)
                .hasCauseInstanceOf(expectedCause)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(expected));
    }

    private void assertErrorCode(ErrorCode expected) {
        assertThatThrownBy(() -> claudeClient.review("prompt"))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(expected));
    }

    private static org.springframework.test.web.client.ResponseCreator success(String body) {
        return withSuccess(body, MediaType.APPLICATION_JSON);
    }

    private static String textContent(String text) {
        String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"");
        return "[{\"type\": \"text\", \"text\": \"%s\"}]".formatted(escaped);
    }

    // stopReasonJson은 JSON 값 그대로(따옴표 포함 문자열 또는 null)를 받는다.
    private static String response(String stopReasonJson, String contentJson) {
        return """
                {
                  "id": "msg_test",
                  "type": "message",
                  "role": "assistant",
                  "model": "claude-sonnet-4-6",
                  "content": %s,
                  "stop_reason": %s,
                  "usage": {"input_tokens": 10, "output_tokens": 20}
                }
                """.formatted(contentJson, stopReasonJson);
    }
}
