package io.github.technoflask.flowpay.gateway.routing;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.http.Fault;
import io.github.technoflask.flowpay.gateway.GatewayTest;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

/** What a client hears when a service is hung, breaks off, or isn't there. */
class UnansweredRequestTest extends GatewayTest {

    @TestConfiguration
    static class ReportingIsDown {

        /** Nothing listens on port 1. */
        @Bean
        @Primary
        ServiceAddresses addresses() {
            return new ServiceAddresses(
                    URI.create(kyc.baseUrl()),
                    URI.create(wallet.baseUrl()),
                    URI.create(notification.baseUrl()),
                    URI.create(payment.baseUrl()),
                    URI.create("http://localhost:1"));
        }
    }

    @Test
    void aHungServiceIsA504AndIsAskedOnlyOnce() {
        wallet.stubFor(any(anyUrl()).willReturn(ok().withFixedDelay(HUNG_MS)));

        customer(HttpMethod.POST, "/api/v1/transfers")
                .exchange()
                .expectStatus()
                .isEqualTo(504)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("GATEWAY_TIMEOUT");

        wallet.verify(1, postRequestedFor(urlEqualTo("/v1/transfers")));
    }

    @Test
    void aBrokenConnectionIsA502AndIsAskedOnlyOnce() {
        wallet.stubFor(
                any(anyUrl()).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        customer(HttpMethod.POST, "/api/v1/transfers")
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("BAD_GATEWAY");

        wallet.verify(1, postRequestedFor(urlEqualTo("/v1/transfers")));
    }

    @Test
    void aServiceThatIsDownIsA503ToTryAgain() {
        withRole("admin", HttpMethod.GET, "/api/v1/admin/summary")
                .exchange()
                .expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("TEMPORARILY_UNAVAILABLE");
    }
}
