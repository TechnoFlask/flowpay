package io.github.technoflask.flowpay.platform.idempotency;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Fails startup on an {@link Idempotent} method the interceptor could not run correctly, rather
 * than on the first request. Each endpoint must:
 *
 * <ul>
 *   <li>have a key TTL to store its keys under;
 *   <li>return a {@code ResponseEntity} with a JSON body, the shape a replay is rebuilt as;
 *   <li>be mapped to POST only;
 *   <li>be proxied, so the interceptor runs at all.
 * </ul>
 */
@RequiredArgsConstructor
final class IdempotentEndpointCheck implements SmartInitializingSingleton {

    /** Bodies a replay can't rebuild: they are not written as JSON. */
    private static final List<Class<?>> NON_JSON_BODIES =
            List.of(CharSequence.class, byte[].class, Resource.class, StreamingResponseBody.class);

    private final ApplicationContext context;
    private final Duration keyTtl;

    /** One {@link Idempotent} handler method and the mapping that routes to it. */
    private record Endpoint(RequestMappingInfo mapping, HandlerMethod handler) {}

    @Override
    public void afterSingletonsInstantiated() {
        List<String> problems = new ArrayList<>();
        for (Endpoint endpoint : idempotentEndpoints()) {
            problems.addAll(problemsWith(context, endpoint.mapping(), endpoint.handler(), keyTtl));
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException(
                    "Misconfigured @Idempotent endpoints: " + String.join("; ", problems));
        }
    }

    private List<Endpoint> idempotentEndpoints() {
        List<Endpoint> endpoints = new ArrayList<>();
        for (RequestMappingHandlerMapping mappings :
                context.getBeansOfType(RequestMappingHandlerMapping.class).values()) {
            mappings.getHandlerMethods()
                    .forEach(
                            (mapping, handler) -> {
                                if (handler.hasMethodAnnotation(Idempotent.class)) {
                                    endpoints.add(new Endpoint(mapping, handler));
                                }
                            });
        }
        return endpoints;
    }

    /** Everything wrong with one endpoint, each as a sentence naming it; empty if it is fine. */
    static List<String> problemsWith(
            ApplicationContext context,
            RequestMappingInfo mapping,
            HandlerMethod handler,
            Duration keyTtl) {
        Method method = handler.getMethod();
        String where = handler.getBeanType().getSimpleName() + "." + method.getName();
        List<String> problems = new ArrayList<>();
        checkKeyTtl(keyTtl, where, problems);
        checkReturnsJsonResponseEntity(method, where, problems);
        checkPostOnly(mapping, where, problems);
        checkProxied(context, handler, where, problems);
        return problems;
    }

    private static void checkKeyTtl(Duration keyTtl, String where, List<String> problems) {
        if (keyTtl == null || keyTtl.isNegative() || keyTtl.isZero()) {
            problems.add(
                    where
                            + ": set "
                            + IdempotencyAutoConfiguration.KEY_TTL
                            + " (and add the idempotency_key table)");
        }
    }

    private static void checkReturnsJsonResponseEntity(
            Method method, String where, List<String> problems) {
        if (!ResponseEntity.class.isAssignableFrom(method.getReturnType())) {
            problems.add(where + " must return ResponseEntity, the type a replay is built as");
            return;
        }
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

    private static void checkPostOnly(
            RequestMappingInfo mapping, String where, List<String> problems) {
        Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
        if (!methods.equals(Set.of(RequestMethod.POST))) {
            problems.add(where + " must be mapped to POST only");
        }
    }

    /** The method can be intercepted, and its bean actually is a proxy. */
    private static void checkProxied(
            ApplicationContext context,
            HandlerMethod handler,
            String where,
            List<String> problems) {
        int modifiers = handler.getMethod().getModifiers();
        boolean interceptable =
                !Modifier.isPrivate(modifiers)
                        && !Modifier.isFinal(modifiers)
                        && !Modifier.isStatic(modifiers);
        if (!interceptable || !AopUtils.isAopProxy(bean(context, handler))) {
            problems.add(where + " is not proxied: it must not be private, final or static");
        }
    }

    /** The handler's bean; MVC holds it by name until it is first used. */
    private static Object bean(ApplicationContext context, HandlerMethod handler) {
        return handler.getBean() instanceof String name ? context.getBean(name) : handler.getBean();
    }
}
