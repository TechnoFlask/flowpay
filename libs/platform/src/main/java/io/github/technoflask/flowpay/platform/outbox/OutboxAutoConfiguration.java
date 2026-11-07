package io.github.technoflask.flowpay.platform.outbox;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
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
 * <p>The replication-slot lag gauge is registered when {@code flowpay.outbox.replication-slot}
 * names the service's Debezium slot (the {@code slot.name} in {@code infra/debezium/}).
 *
 * <p>The purge runs when {@code flowpay.outbox.retention} is set, every {@code
 * flowpay.outbox.purge-interval} (default 1h). Services without an outbox table set neither.
 */
@AutoConfiguration(after = JooqAutoConfiguration.class)
@ConditionalOnClass(DSLContext.class)
@ConditionalOnBean(DSLContext.class)
public class OutboxAutoConfiguration {

    @Bean
    Outbox outbox(
            DSLContext dsl,
            JsonMapper jsonMapper,
            ObjectProvider<Clock> clock,
            ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator) {
        return new Outbox(
                dsl,
                jsonMapper,
                clock.getIfAvailable(Clock::systemUTC),
                Outbox.traceparentFrom(carrier -> inject(tracer, propagator, carrier)));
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
    @ConditionalOnProperty("flowpay.outbox.retention")
    OutboxPurge outboxPurge(
            DSLContext dsl,
            ObjectProvider<Clock> clock,
            @Value("${flowpay.outbox.retention}") Duration retention) {
        return new OutboxPurge(dsl, clock.getIfAvailable(Clock::systemUTC), retention);
    }

    @Bean
    @ConditionalOnProperty("flowpay.outbox.retention")
    OutboxPurgeSchedule outboxPurgeSchedule(
            OutboxPurge purge, @Value("${flowpay.outbox.purge-interval:1h}") Duration interval) {
        return new OutboxPurgeSchedule(purge, interval);
    }

    /** Writes the current span's W3C trace context into the carrier, if there is a span. */
    private static void inject(
            ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator,
            Map<String, String> carrier) {
        Tracer currentTracer = tracer.getIfAvailable();
        Propagator currentPropagator = propagator.getIfAvailable();
        if (currentTracer == null || currentPropagator == null) {
            return;
        }
        Span span = currentTracer.currentSpan();
        if (span != null) {
            currentPropagator.inject(span.context(), carrier, Map::put);
        }
    }
}
