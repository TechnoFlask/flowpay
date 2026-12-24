package io.github.technoflask.flowpay.kyc;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.platform.events.PreparedEventHandler;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Event consumption while the kyc database is down. Postgres itself keeps running, since the test
 * JVM shares it: it drops the kyc database's connections and refuses new ones, which is all a
 * service sees of an outage.
 *
 * <p>The context is closed afterwards, so no listener of this test outlives it.
 */
@SpringBootTest(
        properties = {
            "flowpay.kafka.retry.initial-interval=50ms",
            "flowpay.kafka.retry.max-interval=100ms",
            "spring.datasource.hikari.connection-timeout=250"
        })
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class EventConsumerOutageTest {

    private static final String TOPIC = "flowpay.test.outage";
    private static final String GROUP = "kyc-service.outage-test";
    private static final String NOTED = "flowpay.test.Noted";
    private static final String KILLS_ITS_CONNECTION = "kills its connection";
    private static final String OUTAGE_ALERT = "The database has not answered since";

    @Autowired private Handler handler;

    record Noted(@NotBlank String note) {}

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
        ServiceKafka.register(registry);
        ServiceKafka.createTopics(TOPIC, TOPIC + ".DLT");
    }

    @TestConfiguration
    static class Listener {

        @Bean
        Handler outageHandler(DSLContext dsl) {
            return new Handler(dsl);
        }

        @Bean
        EventDispatcher outageDispatcher(EventDispatchers dispatchers, Handler handler) {
            return dispatchers.builder().onPrepared(NOTED, 1, Noted.class, handler).build();
        }

        @Bean
        TestListener outageListener(EventDispatcher outageDispatcher) {
            return new TestListener(outageDispatcher);
        }
    }

    @RequiredArgsConstructor
    static class TestListener {

        private final EventDispatcher dispatcher;

        @KafkaListener(topics = TOPIC, groupId = GROUP)
        public void onEvent(ConsumerRecord<String, String> record) {
            dispatcher.dispatch(record);
        }
    }

    /** Counts the attempts before the database is needed, and the events handled, in order. */
    @RequiredArgsConstructor
    static class Handler implements PreparedEventHandler<Noted, String> {

        final Map<UUID, AtomicInteger> attempts = new ConcurrentHashMap<>();
        final List<UUID> handled = new CopyOnWriteArrayList<>();
        private final DSLContext dsl;

        int attempts(UUID event) {
            return attempts.computeIfAbsent(event, id -> new AtomicInteger()).get();
        }

        @Override
        public String prepare(ConsumedEvent<Noted> event) {
            attempts.computeIfAbsent(event.id(), id -> new AtomicInteger()).incrementAndGet();
            return event.payload().note();
        }

        @Override
        public void handle(ConsumedEvent<Noted> event, String note) {
            if (note.equals(KILLS_ITS_CONNECTION)) {
                dsl.fetch("SELECT pg_terminate_backend(pg_backend_pid())");
            }
            handled.add(event.id());
        }
    }

    @AfterEach
    void databaseIsUp() {
        ServicePostgres.executeAsSuperuser("ALTER DATABASE kyc ALLOW_CONNECTIONS true");
    }

    /** However long it lasts: many more attempts than the 5 that dead-letter an event. */
    @Test
    void eventsWaitForTheDatabaseAndAreThenHandledInOrder(CapturedOutput output) {
        UUID key = UUID.randomUUID();
        UUID before = send(key, "before");
        await().atMost(Duration.ofSeconds(30)).until(() -> handler.handled.contains(before));

        databaseGoesDown();
        UUID first = send(key, "first");
        UUID second = send(key, "second");
        await().atMost(Duration.ofSeconds(60)).until(() -> handler.attempts(first) >= 8);
        assertThat(handler.handled).doesNotContain(first);
        assertThat(handler.attempts(second)).isZero();

        databaseIsUp();
        await().atMost(Duration.ofSeconds(30)).until(() -> handler.handled.contains(second));

        assertThat(handler.handled).containsSubsequence(before, first, second);
        assertThat(output.getAll())
                .containsOnlyOnce(OUTAGE_ALERT)
                .containsOnlyOnce("The database answers again")
                .doesNotContain("was not handled by");
    }

    /** It looks like an outage to the event, but the database answers everyone else. */
    @Test
    void anEventThatBreaksItsOwnConnectionIsDeadLettered(CapturedOutput output) {
        UUID key = UUID.randomUUID();
        UUID strange = send(key, KILLS_ITS_CONNECTION);
        UUID next = send(key, "next");
        await().atMost(Duration.ofSeconds(30)).until(() -> handler.handled.contains(next));

        assertThat(handler.attempts(strange)).isEqualTo(5);
        assertThat(handler.handled).doesNotContain(strange);
        assertThat(output.getAll())
                .containsOnlyOnce("Event " + strange + " (" + NOTED + ")")
                .contains("was not handled by " + GROUP)
                .doesNotContain(OUTAGE_ALERT);
    }

    private static void databaseGoesDown() {
        ServicePostgres.executeAsSuperuser("ALTER DATABASE kyc ALLOW_CONNECTIONS false");
        ServicePostgres.executeAsSuperuser(
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'kyc'");
    }

    private static UUID send(UUID key, String note) {
        UUID id = UUID.randomUUID();
        ProducerRecord<String, String> record =
                new ProducerRecord<>(TOPIC, key.toString(), "{\"note\":\"" + note + "\"}");
        record.headers()
                .add("ce_id", id.toString().getBytes(UTF_8))
                .add("ce_type", NOTED.getBytes(UTF_8))
                .add("ce_eventversion", "1".getBytes(UTF_8))
                .add("ce_subject", key.toString().getBytes(UTF_8));
        try (KafkaProducer<String, String> producer =
                new KafkaProducer<>(
                        Map.of(
                                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                ServiceKafka.bootstrapServers()),
                        new StringSerializer(),
                        new StringSerializer())) {
            producer.send(record).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return id;
    }
}
