package com.campuspolio.global.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CustomException 로그 수준: 5xx는 ERROR(오류 알람 대상), 4xx는 WARN.
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("5xx 오류 코드는 ERROR로 남긴다")
    void serverSideError_logsAtError() {
        handler.handleCustomException(new CustomException(ErrorCode.PROJECT_REVIEW_UPSTREAM_ERROR));

        assertThat(appender.list)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(event.getFormattedMessage()).contains("PROJECT_REVIEW_UPSTREAM_ERROR");
                });
    }

    @Test
    @DisplayName("4xx 오류 코드는 WARN으로 남긴다")
    void clientSideError_logsAtWarn() {
        handler.handleCustomException(new CustomException(ErrorCode.PROJECT_NOT_FOUND));

        assertThat(appender.list)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage()).contains("code=PROJECT_NOT_FOUND");
                });
    }
}
