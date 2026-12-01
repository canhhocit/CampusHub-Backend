package com.campushub.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

public class RequestCorrelationFilter extends OncePerRequestFilter {
    public static final String HEADER_NAME = "X-Request-ID";
    public static final String MDC_KEY = "requestId";
    private static final String REQUEST_ATTRIBUTE = RequestCorrelationFilter.class.getName() + ".requestId";
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Logger log = LoggerFactory.getLogger(RequestCorrelationFilter.class);

    public static boolean isValidRequestId(String value) {
        return value != null && value.length() <= 64 && VALID_ID.matcher(value).matches();
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = (String) request.getAttribute(REQUEST_ATTRIBUTE);
        if (requestId == null) {
            var values = request.getHeaders(HEADER_NAME);
            String candidate = values.hasMoreElements() ? values.nextElement() : null;
            requestId = !values.hasMoreElements() && isValidRequestId(candidate)
                    ? candidate : UUID.randomUUID().toString();
            request.setAttribute(REQUEST_ATTRIBUTE, requestId);
        }
        MDC.put(MDC_KEY, requestId);
        long started = System.nanoTime();
        int status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        try {
            response.setHeader(HEADER_NAME, requestId);
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            try {
                if (!request.isAsyncStarted()) {
                    Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                    log.info("request_complete requestId={} route={} status={} durationMs={}",
                            requestId, route == null ? "unknown" : route, status,
                            (System.nanoTime() - started) / 1_000_000);
                }
            } finally {
                MDC.remove(MDC_KEY);
            }
        }
    }

    @Override
    protected void doFilterNestedErrorDispatch(HttpServletRequest request, HttpServletResponse response,
                                               FilterChain chain) throws ServletException, IOException {
        String outerRequestId = MDC.get(MDC_KEY);
        try {
            doFilterInternal(request, response, chain);
        } finally {
            // The enclosing request dispatch still owns this thread until its finally block.
            if (outerRequestId != null) {
                MDC.put(MDC_KEY, outerRequestId);
            }
        }
    }
}
