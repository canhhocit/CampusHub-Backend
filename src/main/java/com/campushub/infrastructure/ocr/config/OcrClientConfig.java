package com.campushub.infrastructure.ocr.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
    public RestClient.Builder ocrRestClientBuilder(OcrProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory);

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
