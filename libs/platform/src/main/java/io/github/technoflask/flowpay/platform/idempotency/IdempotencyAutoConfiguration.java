package io.github.technoflask.flowpay.platform.idempotency;

import io.github.technoflask.flowpay.platform.retention.RetentionPurge;
import io.github.technoflask.flowpay.platform.retention.RetentionPurgeSchedule;
import java.time.Clock;
import java.time.Duration;
import org.aopalliance.intercept.MethodInterceptor;
import org.jooq.DSLContext;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.jooq.autoconfigure.JooqAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link Idempotent} endpoints (#34) for web services with a database. Backs off without jOOQ.
 *
 * <ul>
 *   <li>{@code flowpay.idempotency.key-ttl}: how long a key lives (wallet-service: 24h). A service
 *       with {@link Idempotent} endpoints must set it, and setting it also turns on the purge of
 *       expired keys, every {@code flowpay.idempotency.purge-interval} (default 1h). Services
 *       without an {@code idempotency_key} table leave it unset.
 *   <li>{@code flowpay.idempotency.lock-timeout} (default 2s): the transaction's {@code
 *       lock_timeout} (ADR-0006).
 * </ul>
 *
 * The advisor is an infrastructure bean, like {@code @Transactional}'s, so Boot's auto-proxy
 * creator applies it without AspectJ. It resolves its collaborators on first use, so creating it
 * early (as advisors are) pulls no other bean forward.
 */
@AutoConfiguration(after = {JooqAutoConfiguration.class, TransactionAutoConfiguration.class})
@ConditionalOnClass(DSLContext.class)
@ConditionalOnBean({DSLContext.class, PlatformTransactionManager.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class IdempotencyAutoConfiguration {

    static final String KEY_TTL = "flowpay.idempotency.key-ttl";

    /**
     * Outside {@code @Transactional} (lowest precedence), so the transaction this opens is the
     * outermost one; inside method security (Spring Security's advisors come first), so an
     * unauthorised call claims no key.
     */
    static final int ADVISOR_ORDER = Ordered.LOWEST_PRECEDENCE - 1000;

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor idempotencyAdvisor(ObjectProvider<IdempotencyInterceptor> interceptor) {
        MethodInterceptor lazy = invocation -> interceptor.getObject().invoke(invocation);
        DefaultPointcutAdvisor advisor =
                new DefaultPointcutAdvisor(
                        AnnotationMatchingPointcut.forMethodAnnotation(Idempotent.class), lazy);
        advisor.setOrder(ADVISOR_ORDER);
        return advisor;
    }

    @Bean
    IdempotencyInterceptor idempotencyInterceptor(
            DSLContext dsl,
            PlatformTransactionManager transactionManager,
            JsonMapper jsonMapper,
            ObjectProvider<Clock> clock,
            @Value("${" + KEY_TTL + ":#{null}}") Duration keyTtl,
            @Value("${flowpay.idempotency.lock-timeout:2s}") Duration lockTimeout) {
        // Without the mixin a ProblemDetail's code and errors would nest under "properties".
        JsonMapper mapper =
                jsonMapper
                        .rebuild()
                        .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
                        .build();
        return new IdempotencyInterceptor(
                new IdempotencyStore(dsl),
                readCommittedTemplate(transactionManager),
                new StoredResponseCodec(mapper),
                clock.getIfAvailable(Clock::systemUTC),
                keyTtl,
                lockTimeout);
    }

    @Bean
    IdempotentBodyCapture idempotentBodyCapture() {
        return new IdempotentBodyCapture();
    }

    /**
     * INSERT … ON CONFLICT then SELECT relies on each statement seeing the latest commit; under
     * REPEATABLE READ the waiting duplicate would fail with a serialization error instead. Not a
     * bean: a {@code TransactionTemplate} bean would change when other auto-configurations apply.
     */
    private static TransactionTemplate readCommittedTemplate(
            PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template;
    }

    @Bean
    IdempotentEndpointCheck idempotentEndpointCheck(
            ApplicationContext context, @Value("${" + KEY_TTL + ":#{null}}") Duration keyTtl) {
        return new IdempotentEndpointCheck(context, keyTtl);
    }

    @Bean
    @ConditionalOnProperty(KEY_TTL)
    RetentionPurge idempotencyKeyPurge(DSLContext dsl, ObjectProvider<Clock> clock) {
        // expires_at already holds created_at + the TTL, so nothing is added to it.
        return new RetentionPurge(
                dsl,
                clock.getIfAvailable(Clock::systemUTC),
                IdempotencyKeyTable.NAME,
                IdempotencyKeyTable.EXPIRES_AT_COLUMN,
                Duration.ZERO);
    }

    @Bean
    @ConditionalOnProperty(KEY_TTL)
    RetentionPurgeSchedule idempotencyKeyPurgeSchedule(
            @Qualifier("idempotencyKeyPurge") RetentionPurge purge,
            @Value("${flowpay.idempotency.purge-interval:1h}") Duration interval) {
        return new RetentionPurgeSchedule(purge, interval);
    }
}
