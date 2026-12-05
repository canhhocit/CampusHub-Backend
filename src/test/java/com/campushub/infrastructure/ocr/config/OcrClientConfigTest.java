package com.campushub.infrastructure.ocr.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OcrClientConfigTest {

    @AfterEach
    void clearRequestId() {
        MDC.remove("requestId");
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(OcrClientConfig.class);

    @Test
    void correlationIdIsReadAtExecutionRatherThanClientConstruction() {
        MDC.put("requestId", "construction-id");
        contextRunner.run(context -> {
            RestClient.Builder builder = context.getBean("ocrRestClientBuilder", RestClient.Builder.class);
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            RestClient client = builder.build();
            server.expect(requestTo("http://localhost:8001/api/v1/ocr"))
                    .andExpect(header("X-Request-ID", "execution-one"))
                    .andRespond(withSuccess());
            server.expect(requestTo("http://localhost:8001/api/v1/ocr"))
                    .andExpect(header("X-Request-ID", "execution-two"))
                    .andRespond(withSuccess());
            server.expect(requestTo("http://localhost:8001/api/v1/ocr"))
                    .andExpect(headerDoesNotExist("X-Request-ID"))
                    .andRespond(withSuccess());
            var pendingRequest = client.post().uri("/api/v1/ocr");
            MDC.put("requestId", "execution-one");
            pendingRequest.retrieve().toBodilessEntity();
            MDC.put("requestId", "execution-two");
            client.post().uri("/api/v1/ocr").retrieve().toBodilessEntity();
            MDC.remove("requestId");
            client.post().uri("/api/v1/ocr").retrieve().toBodilessEntity();
            server.verify();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad value", "line\r\nbreak", "\u00e9", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void invalidMdcIsNotForwarded(String id) {
        contextRunner.run(context -> {
            RestClient.Builder builder = context.getBean("ocrRestClientBuilder", RestClient.Builder.class);
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            server.expect(requestTo("http://localhost:8001/api/v1/ocr"))
                    .andExpect(headerDoesNotExist("X-Request-ID"))
                    .andRespond(withSuccess());
            MDC.put("requestId", id);
            builder.build().post().uri("/api/v1/ocr").header("X-Request-ID", "stale-id")
                    .retrieve().toBodilessEntity();
            server.verify();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "test,prod", "prod,test", "test,production"})
    void productionRejectsMissingOrBlankKey(String profiles) {
        var runner = contextRunner.withPropertyValues("spring.profiles.active=" + profiles);
        runner.run(context -> assertThat(context).hasFailed()
                .getFailure().hasRootCauseMessage("OCR_API_KEY must be nonblank in production"));
        for (String key : new String[]{"", "   "}) {
            runner.withPropertyValues("app.ocr.api-key=" + key).run(context ->
                    assertThat(context).hasFailed().getFailure()
                            .hasRootCauseMessage("OCR_API_KEY must be nonblank in production"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "test,prod", "test,production", "dev", "test"})
    void configuredKeyIsSentAsHeader(String profiles) {
        contextRunner.withPropertyValues(
                "spring.profiles.active=" + profiles,
                "app.ocr.api-key=${OCR_API_KEY}",
                "OCR_API_KEY=  shared-test-key  "
        ).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(RestClient.class);
            RestClient.Builder builder = context.getBean("ocrRestClientBuilder", RestClient.Builder.class);
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            server.expect(requestTo("http://localhost:8001/api/v1/ocr"))
                    .andExpect(header("X-Internal-Api-Key", "shared-test-key"))
                    .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
            builder.build().post().uri("/api/v1/ocr").retrieve().toBodilessEntity();
            server.verify();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "dev", "test", "test,dev"})
    void nonProductionAllowsMissingKey(String profiles) {
        contextRunner.withPropertyValues("spring.profiles.active=" + profiles).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(RestClient.class);
            RestClient.Builder builder = context.getBean("ocrRestClientBuilder", RestClient.Builder.class);
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            server.expect(requestTo("http://localhost:8001/api/v1/ocr"))
                    .andExpect(headerDoesNotExist("X-Internal-Api-Key"))
                    .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
            builder.build().post().uri("/api/v1/ocr").retrieve().toBodilessEntity();
            server.verify();
        });
    }
}
