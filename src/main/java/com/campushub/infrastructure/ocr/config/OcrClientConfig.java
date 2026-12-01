package com.campushub.infrastructure.ocr.config;

import com.campushub.common.security.RequestCorrelationFilter;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Spring configuration providing RestClient and connection factory for OCR service integration.
 */
@Configuration
@EnableConfigurationProperties(OcrProperties.class)
public class OcrClientConfig {

    @Bean
    public RestClient.Builder ocrRestClientBuilder(OcrProperties properties, Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("prod", "production"))
                && (properties.getApiKey() == null || properties.getApiKey().isBlank())) {
            throw new IllegalStateException("OCR_API_KEY must be nonblank in production");
        }

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String requestId = MDC.get(RequestCorrelationFilter.MDC_KEY);
                    if (RequestCorrelationFilter.isValidRequestId(requestId)) {
                        request.getHeaders().set(RequestCorrelationFilter.HEADER_NAME, requestId);
                    } else {
                        request.getHeaders().remove(RequestCorrelationFilter.HEADER_NAME);
                    }
                    return execution.execute(request, body);
                });

        if (properties.getApiKey() != null && !properties.getApiKey().isBlank()) {
            builder.defaultHeader("X-Internal-Api-Key", properties.getApiKey().trim());
        }

        return builder;
    }

    @Bean
    public RestClient ocrRestClient(RestClient.Builder ocrRestClientBuilder) {
        return ocrRestClientBuilder.build();
    }
}
