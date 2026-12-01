package com.campushub.common.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RequestCorrelationSecurityTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "app.cors.allowed-origins=http://localhost:5173");
        context.register(TestConfig.class);
        context.refresh();
        var registration = context.getBean(SecurityConfig.class).requestCorrelationFilter();
        assertThat(registration.getOrder()).isLessThan(SecurityProperties.DEFAULT_FILTER_ORDER);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(registration.getFilter()).apply(springSecurity()).build();
    }

    @AfterEach
    void closeContext() {
        if (context != null) context.close();
        MDC.clear();
    }

    @Test
    void securityUnauthorizedResponseHasCorrelationHeader() throws Exception {
        mvc.perform(get("/private-resource").header("X-Request-ID", "security-denied"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Request-ID", "security-denied"));
        assertThat(MDC.get("requestId")).isNull();
        mvc.perform(get("/private-resource"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("X-Request-ID"));
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void corsAllowsAndExposesCorrelationHeader() throws Exception {
        mvc.perform(options("/private-resource")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "X-Request-ID"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Headers", "X-Request-ID"))
                .andExpect(header().exists("X-Request-ID"));
        mvc.perform(get("/private-resource").header("Origin", "http://localhost:5173"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Access-Control-Expose-Headers", "X-Request-ID"))
                .andExpect(header().exists("X-Request-ID"));
    }

    @Configuration
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {
        @Bean
        JwtAuthFilter jwtAuthFilter() {
            return new JwtAuthFilter(mock(JwtProvider.class), mock(UserDetailsServiceImpl.class),
                    mock(TokenBlacklistService.class));
        }
    }
}
