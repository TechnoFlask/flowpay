package io.github.technoflask.flowpay.payment.topup.api;

import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.event;
import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.newEventId;
import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.sign;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.payment.topup.api.TopUpAcceptanceTest.FakeGateway;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpTraceRepository;
import io.github.technoflask.flowpay.platform.testing.RecordingSpanExporter;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * A top-up's traces (S-25.1–S-25.3): the request's trace runs through the workflow and its
 * activities, Temporal's interceptors carrying it in headers, including the activities on
 * wallet-service's task queue; Stripe's webhook has a trace of its own whose root span links back;
 * both carry the Top-up's id. wallet-service's worker is faked here, but it runs on its own task
 * queue with the same interceptor, which is what continues the trace there.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "flowpay.top-ups.start-wait=2s",
            "flowpay.stripe.webhook-secret=" + TopUpTraceTest.SECRET
        })
@AutoConfigureTracing
@Import(TopUpAcceptanceTest.Fakes.class)
class TopUpTraceTest {

    static final String SECRET = "whsec_trace_test";

    private static final String TOP_UP_ID = "flowpay.top_up.id";
    private static final Duration WITHIN = Duration.ofSeconds(10);
    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @TestConfiguration
    static class Spans {

        @Bean
        RecordingSpanExporter recordingSpanExporter() {
            return new RecordingSpanExporter();
        }
    }

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private RecordingSpanExporter spans;
    @Autowired private TopUpTraceRepository traces;
    @Autowired private WorkflowClient temporal;

    private RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
    }

    /**
     * The workflow's own {@code RunWorkflow} span isn't asserted: Temporal's interceptor ends it
     * only when the workflow returns, minutes to weeks later. Each activity's span is short and
     * exported at once, which is what Tempo shows while a top-up is in flight.
     */
    @Test
    void aTopUpIsOneTraceFromTheRequestThroughItsActivities() {
        UUID id = startTopUp();

        String traceId = requestSpan(id).getTraceId();
        await().atMost(WITHIN)
                .untilAsserted(
                        () ->
                                assertThat(names(spans.spansOf(traceId)))
                                        .anyMatch(
                                                name ->
                                                        name.equals(
                                                                "UpdateWithStartWorkflow:TopUp"))
                                        .anyMatch(name -> name.equals("RunActivity:OpenFunding"))
                                        .anyMatch(
                                                name ->
                                                        name.equals(
                                                                "RunActivity:CreatePaymentIntent")));
        assertThat(traces.find(id)).hasValueSatisfying(tp -> assertThat(tp).contains(traceId));
    }

    @Test
    void theWebhookHasItsOwnTraceLinkedToTheTopUps() {
        UUID id = startTopUp();
        String topUpTrace = requestSpan(id).getTraceId();

        deliver(succeeded(id));
        temporal.newUntypedWorkflowStub(id.toString()).getResult(Void.class);

        SpanData webhook =
                await().atMost(WITHIN)
                        .until(
                                () ->
                                        spans.spansWith(TOP_UP_ID, id.toString()).stream()
                                                .filter(
                                                        span ->
                                                                !span.getTraceId()
                                                                        .equals(topUpTrace))
                                                .findFirst()
                                                .orElse(null),
                                java.util.Objects::nonNull);
        // On the request's root span, the one a person opens in Grafana, not Spring Security's
        // child.
        assertThat(webhook.getParentSpanContext().isValid())
                .as("the webhook's root span")
                .isFalse();
        assertThat(webhook.getName()).isEqualTo("http post " + StripeWebhookController.PATH);
        assertThat(webhook.getLinks())
                .extracting(LinkData::getSpanContext)
                .anySatisfy(linked -> assertThat(linked.getTraceId()).isEqualTo(topUpTrace));

        // FundWallet is scheduled by the workflow's main code, so it stays in the top-up's trace.
        await().atMost(WITHIN)
                .untilAsserted(
                        () ->
                                assertThat(names(spans.spansOf(topUpTrace)))
                                        .contains("RunActivity:FundWallet"));
    }

    private SpanData requestSpan(UUID topUpId) {
        return await().atMost(WITHIN)
                .until(
                        () ->
                                spans.spansWith(TOP_UP_ID, topUpId.toString()).stream()
                                        .findFirst()
                                        .orElse(null),
                        java.util.Objects::nonNull);
    }

    private static List<String> names(List<SpanData> trace) {
        return trace.stream().map(SpanData::getName).toList();
    }

    private UUID startTopUp() {
        String body =
                http.post()
                        .uri("/v1/top-ups")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer " + tokens.token(UUID.randomUUID()))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"amount\": \"500.00\", \"currency\": \"INR\"}")
                        .retrieve()
                        .body(String.class);
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private static String succeeded(UUID topUpId) {
        return event(
                newEventId(),
                "payment_intent.succeeded",
                """
                {"id": "%s", "object": "payment_intent", "amount": 50000, "currency": "inr",
                 "status": "succeeded", "metadata": {"top_up_id": "%s"}}
                """
                        .formatted(FakeGateway.paymentIntentId(topUpId.toString()), topUpId));
    }

    private void deliver(String payload) {
        int status =
                http.post()
                        .uri(StripeWebhookController.PATH)
                        .header("Stripe-Signature", sign(payload, Instant.now(), SECRET))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .exchange((request, response) -> response.getStatusCode().value());
        assertThat(status).isEqualTo(200);
    }
}
