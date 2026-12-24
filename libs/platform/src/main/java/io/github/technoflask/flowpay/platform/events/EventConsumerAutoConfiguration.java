package io.github.technoflask.flowpay.platform.events;

import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import io.github.technoflask.flowpay.platform.retention.RetentionPurge;
import io.github.technoflask.flowpay.platform.retention.RetentionPurgeSchedule;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Duration;
import org.apache.kafka.common.TopicPartition;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jooq.autoconfigure.JooqAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Event consumers (ADR-0002, ADR-0011): error handling for every {@code @KafkaListener}, and, for
 * services with a database, the inbox and {@link EventDispatchers}.
 *
 * <p>A failing record is retried in place, so the events of one aggregate stay in order: {@code
 * flowpay.kafka.retry.attempts} attempts in all (default 5), backing off exponentially from {@code
 * initial-interval} (1s) by {@code multiplier} (2) up to {@code max-interval} (10s). The backoff
 * holds up every partition its consumer thread reads; with no {@code concurrency} set, that is
 * every topic of the {@code @KafkaListener}. The record then goes to {@code <topic>.DLT}, with
 * Spring Kafka's {@code kafka_dlt-*} headers saying why, someone is alerted ({@link
 * DeadLetterAlerts}), and the thread moves on. {@link NonRetryableEventException} and Spring
 * Kafka's own fatal exceptions skip the retries. A database failure reaches this handler without
 * its message, and a Validation gap or Invariant breach skips the retries too ({@code
 * EventFailures}, ADR-0007).
 *
 * <p>While the service's database is down, no attempt counts: the record waits, tried again every
 * {@code max-interval}, and nothing is dead-lettered for it ({@link OutageBackOff}). Blocking costs
 * nothing then, since every event behind it needs the same database.
 *
 * <p>The inbox purge runs when {@code flowpay.inbox.retention} is set, every {@code
 * flowpay.inbox.purge-interval} (default 5h), first a minute after start.
 *
 * <p>Only services that consume events have Spring Kafka (they bring its starter); without it this
 * configuration backs off. The condition names the class as a string, so it is checked before any
 * Kafka type here is loaded.
 */
@ConditionalOnClass(name = "org.springframework.kafka.core.KafkaOperations")
@AutoConfiguration(
        after = {
            KafkaAutoConfiguration.class,
            JooqAutoConfiguration.class,
            TransactionAutoConfiguration.class
        })
public class EventConsumerAutoConfiguration {

    /** The suffix of a topic's dead-letter topic. */
    public static final String DLT_SUFFIX = ".DLT";

    @Bean
    @ConditionalOnBean(KafkaOperations.class)
    CommonErrorHandler kafkaErrorHandler(
            KafkaOperations<?, ?> kafka,
            @Value("${flowpay.kafka.retry.attempts:5}") int attempts,
            @Value("${flowpay.kafka.retry.initial-interval:1s}") Duration initialInterval,
            @Value("${flowpay.kafka.retry.multiplier:2}") double multiplier,
            @Value("${flowpay.kafka.retry.max-interval:10s}") Duration maxInterval,
            ObjectProvider<DatabaseOutage> databaseOutage) {
        // No partition: the producer picks it from the key, so one aggregate's dead letters stay in
        // order whatever the DLT's partition count.
        DeadLetterPublishingRecoverer recoverer =
                new DeadLetterPublishingRecoverer(
                        kafka,
                        (record, exception) -> new TopicPartition(record.topic() + DLT_SUFFIX, -1));
        ExponentialBackOffWithMaxRetries backOff =
                new ExponentialBackOffWithMaxRetries(attempts - 1);
        backOff.setInitialInterval(initialInterval.toMillis());
        backOff.setMultiplier(multiplier);
        backOff.setMaxInterval(maxInterval.toMillis());
        DatabaseOutage outage = databaseOutage.getIfAvailable();
        DefaultErrorHandler errorHandler =
                new DefaultErrorHandler(
                        new DeadLetterAlerts(recoverer),
                        outage == null ? backOff : new OutageBackOff(outage, maxInterval, backOff));
        errorHandler.addNotRetryableExceptions(NonRetryableEventException.class);
        return errorHandler;
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(DSLContext.class)
    @ConditionalOnBean({DSLContext.class, TransactionTemplate.class})
    static class InboxConfiguration {

        @Bean
        DatabaseOutage databaseOutage(DSLContext dsl, ObjectProvider<Clock> clock) {
            return new DatabaseOutage(dsl, clock.getIfAvailable(Clock::systemUTC));
        }

        @Bean
        Inbox inbox(DSLContext dsl, ObjectProvider<Clock> clock, DatabaseOutage databaseOutage) {
            return new Inbox(dsl, clock.getIfAvailable(Clock::systemUTC), databaseOutage);
        }

        @Bean
        EventDispatchers eventDispatchers(
                Inbox inbox,
                JsonMapper jsonMapper,
                Validator validator,
                TransactionTemplate transaction,
                ObjectProvider<ConstraintRegistry> constraints) {
            return new EventDispatchers(
                    inbox,
                    jsonMapper,
                    validator,
                    transaction,
                    constraints.getIfAvailable(ConstraintRegistry::empty));
        }

        @Bean
        @ConditionalOnProperty("flowpay.inbox.retention")
        RetentionPurge inboxPurge(
                DSLContext dsl,
                ObjectProvider<Clock> clock,
                @Value("${flowpay.inbox.retention}") Duration retention) {
            return new RetentionPurge(
                    dsl,
                    clock.getIfAvailable(Clock::systemUTC),
                    "inbox",
                    "processed_at",
                    retention);
        }

        @Bean
        @ConditionalOnProperty("flowpay.inbox.retention")
        RetentionPurgeSchedule inboxPurgeSchedule(
                @Qualifier("inboxPurge") RetentionPurge purge,
                @Value("${flowpay.inbox.purge-interval:5h}") Duration interval) {
            return new RetentionPurgeSchedule(purge, interval);
        }
    }
}
