package io.github.technoflask.flowpay.platform.idempotency;

import io.github.technoflask.flowpay.platform.retention.RetentionPurge;
import io.github.technoflask.flowpay.platform.retention.RetentionPurgeSchedule;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.aopalliance.intercept.MethodInterceptor;
import org.jooq.DSLContext;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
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
import org.springframework.core.ResolvableType;
import org.springframework.core.io.Resource;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link Idempotent} endpoints (#34) for web services with a database. Backs off without jOOQ.
 *
 * <ul>
 *   <li>{@code flowpay.idempotency.key-ttl}: how long a key lives (S-11.10: 24h). A service with
 *       {@link Idempotent} endpoints must set it, and setting it also turns on the purge of expired
 *       keys, every {@code flowpay.idempotency.purge-interval} (default 1h). Services without an
 *       {@code idempotency_key} table leave it unset.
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

    /** Bodies a replay can't rebuild: they are not written as JSON. */
    private static final List<Class<?>> NON_JSON_BODIES =
            List.of(CharSequence.class, byte[].class, Resource.class, StreamingResponseBody.class);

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
                transactionManager,
                mapper,
                clock.getIfAvailable(Clock::systemUTC),
                keyTtl,
                lockTimeout);
    }

    @Bean
    IdempotentBodyCapture idempotentBodyCapture() {
        return new IdempotentBodyCapture();
    }

    /** Fails startup on an {@link Idempotent} method the interceptor could not run correctly. */
    @Bean
    SmartInitializingSingleton idempotentEndpointCheck(
            ApplicationContext context, @Value("${" + KEY_TTL + ":#{null}}") Duration keyTtl) {
        return () -> {
            List<String> problems = new ArrayList<>();
            for (RequestMappingHandlerMapping mapping :
                    context.getBeansOfType(RequestMappingHandlerMapping.class).values()) {
                for (Map.Entry<RequestMappingInfo, HandlerMethod> entry :
                        mapping.getHandlerMethods().entrySet()) {
                    HandlerMethod handler = entry.getValue();
                    if (handler.hasMethodAnnotation(Idempotent.class)) {
                        problems.addAll(check(context, entry.getKey(), handler, keyTtl));
                    }
                }
            }
            if (!problems.isEmpty()) {
                throw new IllegalStateException(
                        "Misconfigured @Idempotent endpoints: " + String.join("; ", problems));
            }
        };
    }

    static List<String> check(
            ApplicationContext context,
            RequestMappingInfo mapping,
            HandlerMethod handler,
            Duration keyTtl) {
        List<String> problems = new ArrayList<>();
        Method method = handler.getMethod();
        String where = handler.getBeanType().getSimpleName() + "." + method.getName();
        if (keyTtl == null || keyTtl.isNegative() || keyTtl.isZero()) {
            problems.add(where + ": set " + KEY_TTL + " (and add the idempotency_key table)");
        }
        if (!ResponseEntity.class.isAssignableFrom(method.getReturnType())) {
            problems.add(where + " must return ResponseEntity, the type a replay is built as");
        } else {
            Class<?> body =
                    ResolvableType.forMethodReturnType(method)
                            .as(ResponseEntity.class)
                            .getGeneric(0)
                            .resolve(Object.class);
            if (NON_JSON_BODIES.stream().anyMatch(type -> type.isAssignableFrom(body))) {
                problems.add(
                        where
                                + " must return a JSON body (a record, Map or ProblemDetail), not "
                                + body.getSimpleName());
            }
        }
        Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
        if (!methods.equals(Set.of(RequestMethod.POST))) {
            problems.add(where + " must be mapped to POST only");
        }
        int modifiers = method.getModifiers();
        Object bean =
                handler.getBean() instanceof String name
                        ? context.getBean(name)
                        : handler.getBean();
        if (Modifier.isPrivate(modifiers)
                || Modifier.isFinal(modifiers)
                || Modifier.isStatic(modifiers)
                || !AopUtils.isAopProxy(bean)) {
            problems.add(where + " is not proxied: it must not be private, final or static");
        }
        return problems;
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
