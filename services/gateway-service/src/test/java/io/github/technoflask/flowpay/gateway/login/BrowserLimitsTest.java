package io.github.technoflask.flowpay.gateway.login;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.gateway.GatewayTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

/**
 * What the rate limits mean for browsers. They all come from one address here, like people behind
 * one router. One test, because its later parts need the address used up.
 */
@TestPropertySource(
        properties = {
            "flowpay.gateway.requests-per-minute.without-login=5",
            "flowpay.gateway.requests-per-minute.logged-out-me=3",
            "flowpay.gateway.requests-per-minute.transfers=2"
        })
class BrowserLimitsTest extends GatewayTest {

    private static final String LOGIN = "/oauth2/authorization/keycloak";
    private static final String WALLET = "/api/v1/wallets/me";
    private static final String ME = "/api/v1/me";
    private static final String TRANSFERS = "/api/v1/transfers";

    @LocalServerPort private int port;

    @BeforeEach
    void freshKeycloak() {
        StandInKeycloak.on(tokens).reset();
    }

    @Test
    void loginAttemptsAreLimitedByAddressAndLoggedInBrowsersByCustomer() {
        TestBrowser browser = new TestBrowser(port);
        browser.logIn(); // Two requests: the start, and the way back from Keycloak.

        TestBrowser stranger = new TestBrowser(port);
        // Looking at the public page takes nothing from the login attempts below.
        for (int i = 0; i < 3; i++) {
            assertThat(stranger.get(ME).statusCode()).isEqualTo(401);
        }
        assertThat(stranger.get(ME).statusCode()).isEqualTo(429);

        for (int i = 0; i < 3; i++) {
            assertThat(stranger.get(LOGIN).statusCode()).isEqualTo(302);
        }
        assertThat(stranger.get(LOGIN).statusCode()).isEqualTo(429);
        assertThat(stranger.get(WALLET).statusCode()).isEqualTo(429);

        // A made-up session cookie is no login.
        stranger.cookies.put(TestBrowser.SESSION, "made-up");
        assertThat(stranger.get(WALLET).statusCode()).isEqualTo(429);

        // The browser that is logged in doesn't notice, and has its own limits.
        assertThat(browser.get(ME).statusCode()).isEqualTo(200);
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
        assertThat(browser.post(TRANSFERS).statusCode()).isEqualTo(200);
        assertThat(browser.post(TRANSFERS).statusCode()).isEqualTo(200);
        assertThat(browser.post(TRANSFERS).statusCode()).isEqualTo(429);
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
    }
}
