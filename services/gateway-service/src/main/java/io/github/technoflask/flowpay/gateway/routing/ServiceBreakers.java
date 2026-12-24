package io.github.technoflask.flowpay.gateway.routing;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * A circuit breaker per service. While a service keeps failing, its breaker is open and requests
 * for it are refused at once with a {@link CallNotPermittedException}, instead of each waiting out
 * the timeout. The other services' requests go on. Settings are in {@code application.yml}.
 *
 * <p>A failure is the service's: no connection, no answer, or a server error. Any other answer is a
 * working service's, "insufficient balance" included. So is a 503: payment-service gives one
 * quickly when only starting top-ups is down, and everything else there still works.
 */
@Component
@Slf4j
class ServiceBreakers {

    private final CircuitBreakerRegistry registry;

    ServiceBreakers(CircuitBreakerRegistry registry) {
        this.registry = registry;
        registry.getEventPublisher()
                .onEntryAdded(
                        added ->
                                added.getAddedEntry()
                                        .getEventPublisher()
                                        .onStateTransition(ServiceBreakers::logTransition));
    }

    private static void logTransition(CircuitBreakerOnStateTransitionEvent event) {
        log.warn(
                "Circuit breaker for {}-service: {}",
                event.getCircuitBreakerName(),
                event.getStateTransition());
    }

    /**
     * The same breaker each time for one service. Belongs last among a route's filters, so it sees
     * only what the service did.
     */
    HandlerFilterFunction<ServerResponse, ServerResponse> breaker(String service) {
        CircuitBreaker breaker = registry.circuitBreaker(service);
        return (request, next) -> {
            breaker.acquirePermission();
            long start = breaker.getCurrentTimestamp();
            try {
                ServerResponse answer = next.handle(request);
                long took = breaker.getCurrentTimestamp() - start;
                if (isFailure(answer.statusCode())) {
                    breaker.onError(
                            took,
                            breaker.getTimestampUnit(),
                            new HttpServerErrorException(answer.statusCode()));
                } else {
                    breaker.onSuccess(took, breaker.getTimestampUnit());
                }
                return answer;
            } catch (ResourceAccessException ex) {
                breaker.onError(
                        breaker.getCurrentTimestamp() - start, breaker.getTimestampUnit(), ex);
                throw ex;
            } catch (Throwable ex) {
                // Ours. Without this the breaker would wait forever for how the request went.
                breaker.releasePermission();
                throw ex;
            }
        };
    }

    private static boolean isFailure(HttpStatusCode status) {
        return status.is5xxServerError() && !status.isSameCodeAs(HttpStatus.SERVICE_UNAVAILABLE);
    }
}
