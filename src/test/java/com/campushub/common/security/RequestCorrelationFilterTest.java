package com.campushub.common.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.campushub.common.exception.GlobalExceptionHandler;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestCorrelationFilterTest {
    private final RequestCorrelationFilter filter = new RequestCorrelationFilter();

    @AfterEach
    void cleanMdc() {
        MDC.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc_123-XYZ", "a", "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-"})
    void validIdIsAvailableDuringRequestAndRemovedAfterward(String id) throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Request-ID", id);
        var response = new MockHttpServletResponse();
        MDC.put("unrelated", "preserved");
        MDC.put("requestId", "stale-thread-value");
        filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("requestId")).isEqualTo(id);
            assertThat(response.getHeader("X-Request-ID")).isEqualTo(id);
        });
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("unrelated")).isEqualTo("preserved");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"bad value", " leading", "trailing ", "line\r\nbreak", "a,b", "\u00e9", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void missingOrInvalidIdIsReplacedWithUuid(String id) throws Exception {
        var request = new MockHttpServletRequest();
        if (id != null) {
            request.addHeader("X-Request-ID", id);
        }
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {});
        String generated = response.getHeader("X-Request-ID");
        assertThat(UUID.fromString(generated).toString()).isEqualTo(generated);
        assertThat(generated).isNotEqualTo(id);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void repeatedHeadersAreNotAcceptedAndIndependentRequestsGetDifferentIds() throws Exception {
        var first = new MockHttpServletRequest();
        first.addHeader("X-Request-ID", "first");
        first.addHeader("X-Request-ID", "second");
        var firstResponse = new MockHttpServletResponse();
        var secondResponse = new MockHttpServletResponse();
        filter.doFilter(first, firstResponse, (req, res) -> {});
        filter.doFilter(new MockHttpServletRequest(), secondResponse, (req, res) -> {});
        assertThat(firstResponse.getHeader("X-Request-ID")).isNotIn("first", "second")
                .isNotEqualTo(secondResponse.getHeader("X-Request-ID"));
    }

    @Test
    void exceptionsPropagateWithHeaderAndMdcCleanup() {
        for (Exception failure : new Exception[]{new ServletException("secret"), new IOException("secret"),
                new IllegalStateException("secret")}) {
            var request = new MockHttpServletRequest();
            request.addHeader("X-Request-ID", "failed-request");
            var response = new MockHttpServletResponse();
            assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
                if (failure instanceof ServletException servletException) throw servletException;
                if (failure instanceof IOException ioException) throw ioException;
                throw (RuntimeException) failure;
            })).isSameAs(failure);
            assertThat(response.getHeader("X-Request-ID")).isEqualTo("failed-request");
            assertThat(MDC.get("requestId")).isNull();
        }
    }

    @Test
    void asyncAndErrorRedispatchReuseIdAndCleanMdc() throws Exception {
        var request = new MockHttpServletRequest();
        request.setAsyncSupported(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> request.startAsync());
        String id = response.getHeader("X-Request-ID");
        assertThat(MDC.get("requestId")).isNull();
        request.setAsyncStarted(false);
        request.setDispatcherType(DispatcherType.ASYNC);
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertThat(MDC.get("requestId")).isEqualTo(id));
        assertThat(MDC.get("requestId")).isNull();
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/private-value");
        var errorResponse = new MockHttpServletResponse();
        assertThatThrownBy(() -> filter.doFilter(request, errorResponse, (req, res) -> {
            assertThat(MDC.get("requestId")).isEqualTo(id);
            throw new ServletException("failure during error dispatch");
        })).isInstanceOf(ServletException.class);
        assertThat(errorResponse.getHeader("X-Request-ID")).isEqualTo(id);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void nestedErrorDispatchRestoresOuterContextUntilRequestFinishes() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Request-ID", "nested-error");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            request.setDispatcherType(DispatcherType.ERROR);
            request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/private-value");
            filter.doFilter(request, new MockHttpServletResponse(), (nestedReq, nestedRes) ->
                    assertThat(MDC.get("requestId")).isEqualTo("nested-error"));
            assertThat(MDC.get("requestId")).isEqualTo("nested-error");
        });
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void logsContainOnlyTemplateOrUnknownAndSafeExceptionType() throws Exception {
        Logger filterLogger = (Logger) LoggerFactory.getLogger(RequestCorrelationFilter.class);
        Logger exceptionLogger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        filterLogger.addAppender(events);
        exceptionLogger.addAppender(events);
        try {
            var request = new MockHttpServletRequest("POST", "/people/private-identity");
            request.setQueryString("token=private-token");
            request.addHeader("Authorization", "Bearer private-credential");
            request.setContent("private-body".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                var result = new GlobalExceptionHandler().handleGlobalException(
                        new IllegalStateException("private-exception-message"));
                assertThat(result.getBody().get("message")).doesNotContain("private-exception-message");
            });
            var mappedRequest = new MockHttpServletRequest("GET", "/people/private-identity");
            mappedRequest.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/people/{id}");
            filter.doFilter(mappedRequest, new MockHttpServletResponse(), (req, res) -> {});
            assertThat(events.list).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("private-");
                assertThat(event.getThrowableProxy()).isNull();
            });
            assertThat(events.list).extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.contains("route=unknown"))
                    .anyMatch(message -> message.contains("route=/people/{id}"))
                    .anyMatch(message -> message.contains("exceptionType=IllegalStateException"));
        } finally {
            filterLogger.detachAppender(events);
            exceptionLogger.detachAppender(events);
            events.stop();
        }
    }
}
