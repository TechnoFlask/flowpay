package io.github.technoflask.flowpay.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The gateway on a real port, in front of five stand-in services. Each answers any request with its
 * own name, so a test can see where a request ended up. A service has 3s to answer, not 15s: short
 * for the tests of a hung service, long enough that a slow machine doesn't look like one.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.http.clients.read-timeout=3s",
            "flowpay.gateway.keycloak.client-secret=test-secret",
            // Every test comes from this machine's one address. The limits have tests of their own.
            "flowpay.gateway.requests-per-minute.without-login=10000"
        })
public abstract class GatewayTest {

    /** How long a hung service takes: past the read timeout, so the gateway has given up. */
    protected static final int HUNG_MS = 5000;

    protected static final TestTokens tokens = new TestTokens();

    protected static final WireMockServer kyc = start();
    protected static final WireMockServer wallet = start();
    protected static final WireMockServer notification = start();
    protected static final WireMockServer payment = start();
    protected static final WireMockServer reporting = start();

    @LocalServerPort private int port;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("flowpay.gateway.services.kyc", kyc::baseUrl);
        registry.add("flowpay.gateway.services.wallet", wallet::baseUrl);
        registry.add("flowpay.gateway.services.notification", notification::baseUrl);
        registry.add("flowpay.gateway.services.payment", payment::baseUrl);
        registry.add("flowpay.gateway.services.reporting", reporting::baseUrl);
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @BeforeEach
    void everyServiceAnswersWithItsName() {
        answerWith(kyc, "kyc");
        answerWith(wallet, "wallet");
        answerWith(notification, "notification");
        answerWith(payment, "payment");
        answerWith(reporting, "reporting");
    }

    /** A request with no token. The path is sent as given, so encode what needs encoding. */
    protected RestTestClient.RequestBodySpec anonymous(HttpMethod method, String path) {
        return RestTestClient.bindToServer()
                .build()
                .method(method)
                .uri(URI.create("http://localhost:" + port + path));
    }

    /** A request with a Customer's token. */
    protected RestTestClient.RequestBodySpec customer(HttpMethod method, String path) {
        return anonymous(method, path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(UUID.randomUUID()));
    }

    /** A request with a token holding exactly this realm role. */
    protected RestTestClient.RequestBodySpec withRole(String role, HttpMethod method, String path) {
        String token = tokens.token(UUID.randomUUID(), TestTokens.roles(role));
        return anonymous(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    protected static void assertNoServiceWasCalled() {
        List.of(kyc, wallet, notification, payment, reporting)
                .forEach(service -> service.verify(0, anyRequestedFor(anyUrl())));
    }

    private static WireMockServer start() {
        WireMockServer server = new WireMockServer(options().dynamicPort());
        server.start();
        return server;
    }

    private static void answerWith(WireMockServer server, String name) {
        server.resetAll();
        server.stubFor(any(anyUrl()).willReturn(ok(name)));
    }
}
