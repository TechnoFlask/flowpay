package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.jooq.Tables.NOTIFICATION;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.notification.inbox.TestKafka;
import io.github.technoflask.flowpay.platform.testing.RecordingSpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * notification-service's hop of a Transfer's trace (#39): handling a Transfer event continues the
 * trace in its {@code traceparent} header, which wallet-service wrote and Debezium relayed. With
 * wallet-service's {@code TransferTraceTest}, one Transfer is one trace across both services.
 */
@AutoConfigureTracing
class TransferTraceTest extends ServiceTest {

    /** The span in wallet-service that the event's {@code traceparent} names. */
    private static final String PRODUCER_SPAN_ID = "00f067aa0ba902b7";

    @TestConfiguration
    static class Spans {

        @Bean
        RecordingSpanExporter recordingSpanExporter() {
            return new RecordingSpanExporter();
        }
    }

    @Autowired private DSLContext dsl;
    @Autowired private RecordingSpanExporter spans;

    @Test
    void handlingATransferEventContinuesTheProducersTrace() {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        UUID recipient = UUID.randomUUID();
        ProducerRecord<String, String> record =
                Events.transferCompleted(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Events.now(),
                        UUID.randomUUID(),
                        "lucky.comet.04217@flowpay",
                        recipient,
                        "quiet.river.11111@flowpay",
                        "250.00",
                        null);
        record.headers()
                .add(
                        "traceparent",
                        ("00-" + traceId + "-" + PRODUCER_SPAN_ID + "-01").getBytes(UTF_8));

        TestKafka.send(record);

        await().atMost(Duration.ofSeconds(30))
                .until(
                        () ->
                                dsl.fetchCount(
                                                NOTIFICATION,
                                                NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(recipient))
                                        > 0);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () ->
                                assertThat(spans.spansOf(traceId))
                                        .extracting(SpanData::getParentSpanId)
                                        .contains(PRODUCER_SPAN_ID));
    }
}
