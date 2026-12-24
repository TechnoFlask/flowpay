package io.github.technoflask.flowpay.gateway.limits;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

import io.github.technoflask.flowpay.gateway.GatewayTest;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Each limit over real requests. Small ones, all different: a bucket this size gets nothing back
 * for 10 seconds, so a slow test can't pass one request too many.
 */
@TestPropertySource(
        properties = {
            "flowpay.gateway.requests-per-minute.transfers=3",
            "flowpay.gateway.requests-per-minute.top-ups=2",
            "flowpay.gateway.requests-per-minute.other-writes=4",
            "flowpay.gateway.requests-per-minute.reads=5",
            "flowpay.gateway.requests-per-minute.without-login=3",
            "flowpay.gateway.requests-per-minute.stripe-webhooks=6"
        })
class RateLimitsTest extends GatewayTest {

    private static final String WALLET = "/api/v1/wallets/me";
    private static final String TRANSFERS = "/api/v1/transfers";
    private static final String TOP_UPS = "/api/v1/top-ups";

    private static final String TEST_ADDRESS = "X-Test-Address";
    private static final AtomicInteger addresses = new AtomicInteger();

    /** A new one per test, so none starts with another's count. */
    private final String address = newAddress();

    private final UUID customerId = UUID.randomUUID();

    @TestConfiguration(proxyBeanMethods = false)
    static class RequestsFromAnyAddress {

        /** Stands in for the network: the connection's address is what the test says it is. */
        @Bean
        FilterRegistrationBean<Filter> connectionAddress() {
            FilterRegistrationBean<Filter> filter =
                    new FilterRegistrationBean<>(
                            (request, response, chain) ->
                                    chain.doFilter(
                                            new ConnectedFrom((HttpServletRequest) request),
                                            response));
            filter.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return filter;
        }

        private static final class ConnectedFrom extends HttpServletRequestWrapper {

            private ConnectedFrom(HttpServletRequest request) {
                super(request);
            }

            @Override
            public String getRemoteAddr() {
                return getHeader(TEST_ADDRESS);
            }
        }
    }

    // By Customer

    @ParameterizedTest
    @CsvSource({
        "POST, /api/v1/transfers, 3",
        // The same path with the "t" percent-encoded.
        "POST, /api/v1/%74ransfers, 3",
        "POST, /api/v1/top-ups, 2",
        "POST, /api/v1/kyc/applications, 4",
        "DELETE, /api/v1/top-ups/42, 4",
        "GET, /api/v1/transfers, 5",
    })
    void overTheLimitItIsA429AndReachesNoService(String method, String path, int limit) {
        for (int i = 0; i < limit; i++) {
            assertThat(status(as(customerId, HttpMethod.valueOf(method), path))).isEqualTo(200);
        }

        as(customerId, HttpMethod.valueOf(method), path)
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader()
                .value(
                        HttpHeaders.RETRY_AFTER,
                        seconds -> assertThat(Integer.parseInt(seconds)).isBetween(1, 60 / limit))
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("TOO_MANY_REQUESTS")
                .jsonPath("$.traceId")
                .exists();
        int forwarded =
                kyc.findAll(anyRequestedFor(anyUrl())).size()
                        + wallet.findAll(anyRequestedFor(anyUrl())).size()
                        + payment.findAll(anyRequestedFor(anyUrl())).size();
        assertThat(forwarded).isEqualTo(limit);
    }

    @Test
    void oneLimitUsedUpLeavesTheOthers() {
        times(3, () -> as(customerId, POST, TRANSFERS));

        assertThat(status(as(customerId, POST, TRANSFERS))).isEqualTo(429);
        assertThat(status(as(customerId, POST, TOP_UPS))).isEqualTo(200);
        assertThat(status(as(customerId, DELETE, TOP_UPS + "/42"))).isEqualTo(200);
        assertThat(status(as(customerId, GET, WALLET))).isEqualTo(200);
    }

    @Test
    void customersAtOneAddressDontShareALimit() {
        times(3, () -> as(customerId, POST, TRANSFERS));

        assertThat(status(as(UUID.randomUUID(), POST, TRANSFERS))).isEqualTo(200);
    }

    @Test
    void aNewTokenOrAddressDoesntGiveACustomerAFreshLimit() {
        times(
                3,
                () ->
                        as(customerId, POST, TRANSFERS)
                                .headers(headers -> headers.set(TEST_ADDRESS, newAddress())));

        assertThat(status(as(customerId, POST, TRANSFERS))).isEqualTo(429);
    }

    /** Each refusal on a staff path is audited, so they are counted like everything else. */
    @Test
    void refusedStaffPathsAreCountedToo() {
        String staffPath = "/api/v1/admin/summary";
        for (int i = 0; i < 5; i++) {
            assertThat(status(as(customerId, GET, staffPath))).isEqualTo(403);
        }

        assertThat(status(as(customerId, GET, staffPath))).isEqualTo(429);
    }

    // By address

    @Test
    void withoutALoginTheAddressIsLimited() {
        for (int i = 0; i < 3; i++) {
            assertThat(status(from(address, GET, WALLET))).isEqualTo(401);
        }

        assertThat(status(from(address, GET, WALLET))).isEqualTo(429);
        assertThat(status(from(newAddress(), GET, WALLET))).isEqualTo(401);
    }

    @Test
    void refusedTokensAreCountedByAddressAndGoodOnesArent() {
        times(5, () -> as(UUID.randomUUID(), GET, WALLET));
        for (int i = 0; i < 3; i++) {
            assertThat(status(withToken("made.up." + i))).isEqualTo(401);
        }

        assertThat(status(withToken("made.up.again"))).isEqualTo(429);
    }

    @Test
    void aForwardedForHeaderChangesNothing() {
        times(
                3,
                () ->
                        from(address, GET, WALLET)
                                .header("X-Forwarded-For", newAddress())
                                .header("Forwarded", "for=" + newAddress()));

        assertThat(status(from(address, GET, WALLET).header("X-Forwarded-For", newAddress())))
                .isEqualTo(429);
    }

    @Test
    void webhooksHaveTheirOwnLimitPerAddress() {
        times(4, () -> from(address, GET, WALLET));
        for (int i = 0; i < 6; i++) {
            assertThat(status(from(address, POST, "/webhooks/stripe"))).isEqualTo(200);
        }

        assertThat(status(from(address, POST, "/webhooks/stripe"))).isEqualTo(429);
        assertThat(status(from(newAddress(), POST, "/webhooks/stripe"))).isEqualTo(200);
    }

    @Test
    void healthChecksAreNeverLimited() {
        for (int i = 0; i < 10; i++) {
            assertThat(status(from(address, GET, "/actuator/health"))).isEqualTo(200);
        }
    }

    private RestTestClient.RequestBodySpec as(UUID customer, HttpMethod method, String path) {
        String token = tokens.token(customer, TestTokens.roles("customer"));
        return from(address, method, path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private RestTestClient.RequestBodySpec withToken(String token) {
        return from(address, GET, WALLET).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private RestTestClient.RequestBodySpec from(String from, HttpMethod method, String path) {
        return anonymous(method, path).headers(headers -> headers.set(TEST_ADDRESS, from));
    }

    private static void times(int times, Supplier<RestTestClient.RequestBodySpec> request) {
        for (int i = 0; i < times; i++) {
            status(request.get());
        }
    }

    private static int status(RestTestClient.RequestBodySpec request) {
        return request.exchange().returnResult().getStatus().value();
    }

    private static String newAddress() {
        return "203.0.113." + addresses.incrementAndGet();
    }
}
