package io.github.technoflask.flowpay.platform.outbox;

import io.github.technoflask.flowpay.platform.retention.RetentionPurge;
import io.github.technoflask.flowpay.platform.retention.RetentionPurgeSchedule;
import io.github.technoflask.flowpay.platform.schedule.FixedDelaySchedule;
import io.github.technoflask.flowpay.platform.tracing.TraceContexts;
import io.github.technoflask.flowpay.platform.tracing.TracingAutoConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jooq.autoconfigure.JooqAutoConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/**
 * The transactional outbox (ADR-0002) for services with a database. Backs off without jOOQ, so
 * services and tests without one are unaffected.
 *
 * <p>The replication-slot lag gauge is registered, and the slot checked every minute for alerts,
 * when {@code flowpay.outbox.replication-slot} names the service's Debezium slot (the {@code
 * slot.name} in {@code infra/debezium/}).
 *
 * <p>The purge runs when {@code flowpay.outbox.retention} is set, every {@code
 * flowpay.outbox.purge-interval} (default 5h), first a minute after start. Services without an
 * outbox table set neither.
 */
@AutoConfiguration(after = {JooqAutoConfiguration.class, TracingAutoConfiguration.class})
@ConditionalOnClass(DSLContext.class)
@ConditionalOnBean(DSLContext.class)
public class OutboxAutoConfiguration {

    private static final Duration SLOT_CHECK_INTERVAL = Duration.ofMinutes(1);

    @Bean
    Outbox outbox(
            DSLContext dsl,
            JsonMapper jsonMapper,
            ObjectProvider<Clock> clock,
            TraceContexts traceContexts) {
        return new Outbox(
                dsl,
                jsonMapper,
                clock.getIfAvailable(Clock::systemUTC),
                traceContexts::currentTraceparent);
    }

    @Bean
    @ConditionalOnProperty("flowpay.outbox.replication-slot")
    SmartInitializingSingleton replicationSlotLagGauge(
            DSLContext dsl,
            ObjectProvider<MeterRegistry> registry,
            @Value("${flowpay.outbox.replication-slot}") String slotName) {
        ReplicationSlotLag lag = new ReplicationSlotLag(dsl, slotName);
        return () -> registry.ifAvailable(lag::register);
    }

    @Bean
    @ConditionalOnProperty("flowpay.outbox.replication-slot")
    FixedDelaySchedule replicationSlotAlerts(
            DSLContext dsl,
            ObjectProvider<Clock> clock,
            @Value("${flowpay.outbox.replication-slot}") String slotName) {
        return new FixedDelaySchedule(
                "replication-slot-alerts",
                new ReplicationSlotAlerts(
                        dsl,
                        clock.getIfAvailable(Clock::systemUTC),
                        slotName,
                        ReplicationSlotAlerts.BEHIND_BYTES),
                SLOT_CHECK_INTERVAL);
    }

    @Bean
    @ConditionalOnProperty("flowpay.outbox.retention")
    RetentionPurge outboxPurge(
            DSLContext dsl,
            ObjectProvider<Clock> clock,
            @Value("${flowpay.outbox.retention}") Duration retention) {
        return new RetentionPurge(
                dsl, clock.getIfAvailable(Clock::systemUTC), "outbox", "occurred_at", retention);
    }

    @Bean
    @ConditionalOnProperty("flowpay.outbox.retention")
    RetentionPurgeSchedule outboxPurgeSchedule(
            @Qualifier("outboxPurge") RetentionPurge purge,
            @Value("${flowpay.outbox.purge-interval:5h}") Duration interval) {
        return new RetentionPurgeSchedule(purge, interval);
    }
}
