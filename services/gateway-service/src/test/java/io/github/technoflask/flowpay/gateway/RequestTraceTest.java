package io.github.technoflask.flowpay.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.testing.RecordingSpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;

/** One request is one trace through gateway and service, and one log line without its secrets. */
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
class RequestTraceTest extends GatewayTest {

    @TestConfiguration
    static class Spans {

        @Bean
        RecordingSpanExporter recordingSpanExporter() {
            return new RecordingSpanExporter();
        }
    }

    @Autowired private RecordingSpanExporter spans;

    @Test
    void theServiceContinuesTheTraceTheGatewayStarted() {
        customer(HttpMethod.GET, "/api/v1/wallets/me").exchange().expectStatus().isOk();

        // 00-<trace id>-<span id>-01
        String[] traceparent =
                wallet.findAll(getRequestedFor(anyUrl()))
                        .getFirst()
                        .getHeader("traceparent")
                        .split("-");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () ->
                                assertThat(spans.spansOf(traceparent[1]))
                                        .extracting(SpanData::getSpanId)
                                        .contains(traceparent[2])
                                        .hasSizeGreaterThan(1));
    }

    @Test
    void theLogLineHasThePathAndStatusButNoQueryOrToken(CapturedOutput output) {
        customer(HttpMethod.GET, "/api/v1/wallets/me/activity?cursor=secret-cursor")
                .exchange()
                .expectStatus()
                .isOk();

        await().atMost(Duration.ofSeconds(30))
                .until(() -> output.getOut().contains("GET /api/v1/wallets/me/activity 200 in"));
        assertThat(output.getAll()).doesNotContain("secret-cursor").doesNotContain("Bearer");
    }

    @Test
    void aRefusedRequestIsLoggedToo(CapturedOutput output) {
        anonymous(HttpMethod.GET, "/api/v1/wallets/me").exchange().expectStatus().isUnauthorized();

        await().atMost(Duration.ofSeconds(30))
                .until(() -> output.getOut().contains("GET /api/v1/wallets/me 401 in"));
    }
}
