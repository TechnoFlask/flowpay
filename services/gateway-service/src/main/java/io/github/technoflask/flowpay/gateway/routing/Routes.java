package io.github.technoflask.flowpay.gateway.routing;

import static org.springframework.cloud.gateway.server.mvc.filter.AfterFilterFunctions.rewriteResponseHeader;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.removeRequestHeader;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.stripPrefix;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.TokenRelayFilterFunctions.tokenRelay;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.web.servlet.function.RequestPredicates.POST;
import static org.springframework.web.servlet.function.RequestPredicates.path;

import io.github.technoflask.flowpay.platform.ApiPrefix;
import io.github.technoflask.flowpay.platform.authz.Admin;
import io.github.technoflask.flowpay.platform.authz.Ops;
import java.net.URI;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchangeHandlerFunction;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The route table. Only what is listed here can be reached through the gateway; any other path is a
 * 404. Clients put {@code /api} in front of a service's own path, and the gateway takes it off
 * again: {@code /api/v1/transfers} here is {@code /v1/transfers} in wallet-service.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ServiceAddresses.class)
@RequiredArgsConstructor
class Routes {

    private static final String API = "/api";
    private static final String OPS = API + Ops.PATH_PREFIX;
    private static final String NOTIFICATION = "notification";
    private static final String PAYMENT = "payment";

    private final ServiceBreakers breakers;

    /**
     * Makes the platform's filter chain ask for the {@code ops} and {@code admin} roles on this
     * table's staff paths. The services still ask for them too.
     */
    @Bean
    ApiPrefix apiPrefix() {
        return new ApiPrefix(API);
    }

    @Bean
    RouterFunction<ServerResponse> kycRoutes(ServiceAddresses services) {
        return api("kyc", services.kyc(), API + "/v1/kyc/**");
    }

    @Bean
    RouterFunction<ServerResponse> walletRoutes(ServiceAddresses services) {
        return api(
                "wallet",
                services.wallet(),
                API + "/v1/wallets/**",
                API + "/v1/transfers/**",
                API + "/v1/fundings/**",
                OPS + "/fundings/**");
    }

    @Bean
    RouterFunction<ServerResponse> notificationRoutes(ServiceAddresses services) {
        return api(NOTIFICATION, services.notification(), API + "/v1/notifications/**");
    }

    /** Stays open for minutes, so it is forwarded with a client that allows that. */
    @Bean
    RouterFunction<ServerResponse> eventStreamRoute(
            ServiceAddresses services,
            @Qualifier("eventStreamForwarding") ProxyExchangeHandlerFunction forwarding) {
        return api(NOTIFICATION, services.notification(), forwarding, API + "/v1/events");
    }

    @Bean
    RouterFunction<ServerResponse> paymentRoutes(ServiceAddresses services) {
        return api(
                PAYMENT,
                services.payment(),
                API + "/v1/top-ups/**",
                OPS + "/top-ups/**",
                OPS + "/disputes/**");
    }

    @Bean
    RouterFunction<ServerResponse> reportingRoutes(ServiceAddresses services) {
        return api("reporting", services.reporting(), API + Admin.PATH_PREFIX + "/**");
    }

    /** Stripe calls these, not our clients, so they keep their paths and have no {@code /api}. */
    @Bean
    RouterFunction<ServerResponse> stripeWebhookRoutes(ServiceAddresses services) {
        return route("stripe-webhooks")
                .route(POST(StripeWebhooks.TOP_UPS).or(POST(StripeWebhooks.DISPUTES)), http())
                .before(uri(services.payment()))
                .before(WholeBody::readFirst)
                .filter(breakers.breaker(PAYMENT))
                .build();
    }

    private RouterFunction<ServerResponse> api(String service, URI address, String... patterns) {
        return api(service, address, http(), patterns);
    }

    private RouterFunction<ServerResponse> api(
            String service,
            URI address,
            HandlerFunction<ServerResponse> forwarding,
            String... patterns) {
        RequestPredicate anyPattern =
                Arrays.stream(patterns)
                        .map(pattern -> path(pattern))
                        .reduce(RequestPredicate::or)
                        .orElseThrow();
        return route(service)
                .route(anyPattern, forwarding)
                // For a browser session: adds its access token, refreshed first if it has expired.
                // A caller who sent their own token keeps it.
                .filter(tokenRelay())
                // Ours, and no business of a service's.
                .before(removeRequestHeader(HttpHeaders.COOKIE))
                .before(stripPrefix(1))
                .before(uri(address))
                // A service names what it created by its own path; the client needs ours.
                .after(rewriteResponseHeader(HttpHeaders.LOCATION, "^/v1/", API + "/v1/"))
                .before(WholeBody::readFirst)
                .filter(breakers.breaker(service))
                .build();
    }
}
