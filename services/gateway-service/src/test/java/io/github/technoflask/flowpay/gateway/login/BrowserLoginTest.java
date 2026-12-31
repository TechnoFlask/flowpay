package io.github.technoflask.flowpay.gateway.login;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.github.tomakehurst.wiremock.matching.StringValuePattern;
import com.nimbusds.jwt.SignedJWT;
import io.github.technoflask.flowpay.gateway.GatewayTest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;

/** A browser's whole life with the gateway: log in, call, refresh, be logged out. */
class BrowserLoginTest extends GatewayTest {

    private static final String ME = "/api/v1/me";
    private static final String WALLET = "/api/v1/wallets/me";
    private static final String TRANSFERS = "/api/v1/transfers";
    private static final String SETTLE = "/api/v1/ops/top-ups/42/manual-settlement";

    private static final StandInKeycloak keycloak = StandInKeycloak.on(tokens);

    @LocalServerPort private int port;

    private TestBrowser browser;

    @BeforeEach
    void newBrowser() {
        keycloak.reset();
        browser = new TestBrowser(port);
    }

    // Logging in

    @Test
    void aLoginLeavesTheBrowserWithASessionCookieAndNoToken() {
        HttpResponse<String> done = browser.logIn();

        assertThat(done.statusCode()).isEqualTo(302);
        assertThat(TestBrowser.location(done)).hasPath("/").hasNoQuery();
        assertThat(sessionCookieOf(done)).contains("HttpOnly", "Secure", "SameSite=Lax");
        assertThat(browser.get(WALLET).body()).isEqualTo("wallet");
        // Every JWT starts with "eyJ": the header's opening brace and quote in base64.
        assertThat(browser.seen).noneMatch(answer -> answer.contains("eyJ"));
    }

    @Test
    void keycloakIsAskedForThePasswordEveryTimeAndWithPkce() {
        HttpResponse<String> start = browser.get("/oauth2/authorization/keycloak");

        assertThat(TestBrowser.location(start))
                .hasParameter("prompt", "login")
                .hasParameter("code_challenge_method", "S256");
    }

    @Test
    void aSignUpOpensKeycloaksSignUpFormInstead() {
        HttpResponse<String> start = browser.get("/oauth2/authorization/keycloak?sign-up");

        assertThat(TestBrowser.location(start))
                .hasParameter("prompt", "create")
                .hasParameter("code_challenge_method", "S256");
    }

    /** Or a session id planted in someone's browser beforehand would become their login. */
    @Test
    void theSessionGetsANewIdAtLogin() {
        HttpResponse<String> start = browser.get("/oauth2/authorization/keycloak");
        String before = browser.cookies.get(TestBrowser.SESSION);

        browser.follow(start);

        assertThat(before).isNotNull();
        assertThat(browser.cookies.get(TestBrowser.SESSION)).isNotNull().isNotEqualTo(before);
        TestBrowser attacker = new TestBrowser(port);
        attacker.cookies.put(TestBrowser.SESSION, before);
        assertThat(attacker.get(WALLET).statusCode()).isEqualTo(401);
    }

    /** Or an attacker could send someone a link that logs them in to the attacker's account. */
    @Test
    void aLoginCantBeFinishedInABrowserThatDidntStartIt() {
        TestBrowser attacker = new TestBrowser(port);

        HttpResponse<String> done = browser.follow(attacker.get("/oauth2/authorization/keycloak"));

        assertThat(TestBrowser.location(done)).hasParameter("login", "failed");
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(401);
    }

    /**
     * Or, after the back button, they would be in the first account and believe it's the second.
     */
    @Test
    void aSecondLoginOnAUsedLinkEndsTheFirstOneToo() {
        HttpResponse<String> loginPage = browser.get("/oauth2/authorization/keycloak");
        browser.follow(loginPage);
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
        String firstLogin = browser.cookies.get(TestBrowser.SESSION);

        HttpResponse<String> done = browser.follow(loginPage);

        assertThat(TestBrowser.location(done)).hasParameter("login", "old-one-ended");
        assertThat(keycloak.loggedOut).hasSize(1).doesNotContainNull();
        browser.cookies.put(TestBrowser.SESSION, firstLogin);
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(401);

        browser.logIn();
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
    }

    @Test
    void withoutASessionACallIsA401WithNoRedirectAndOpensNoSession() {
        HttpResponse<String> refused = browser.get(WALLET);

        assertThat(refused.statusCode()).isEqualTo(401);
        assertThat(refused.body()).contains("UNAUTHENTICATED");
        assertThat(browser.cookies).doesNotContainKey(TestBrowser.SESSION);
        assertNoServiceWasCalled();
    }

    // Who am I

    @Test
    void theAppLearnsWhoIsLoggedInAndCanThenWrite() throws Exception {
        keycloak.passwordEnteredAgo = Duration.ofMinutes(20);
        browser.logIn();

        HttpResponse<String> me = browser.get(ME);

        assertThat(me.statusCode()).isEqualTo(200);
        String customerId =
                SignedJWT.parse(keycloak.latestAccessToken()).getJWTClaimsSet().getSubject();
        assertThat(me.body())
                .contains(
                        "\"customerId\":\"" + customerId + "\"",
                        "\"displayName\":\"Casey Customer\"",
                        "\"roles\":[]");
        Instant loginEndsAt =
                Instant.parse(me.body().replaceAll(".*\"loginEndsAt\":\"([^\"]+)\".*", "$1"));
        assertThat(loginEndsAt)
                .isCloseTo(
                        Instant.now().plus(40, ChronoUnit.MINUTES), within(1, ChronoUnit.MINUTES));
        // The CSRF cookie came with it.
        assertThat(browser.post(TRANSFERS).statusCode()).isEqualTo(200);
    }

    @Test
    void anAdminIsToldTheirRole() {
        keycloak.role = "admin";
        browser.logIn();

        assertThat(browser.get(ME).body()).contains("\"roles\":[\"admin\"]");
    }

    @Test
    void whoAmIWithoutASessionIsA401() {
        HttpResponse<String> refused = browser.get(ME);

        assertThat(refused.statusCode()).isEqualTo(401);
        assertThat(refused.body()).contains("UNAUTHENTICATED");
    }

    @Test
    void whoAmIIsNotForCallersWithATokenOfTheirOwn() {
        customer(HttpMethod.GET, ME).exchange().expectStatus().isNotFound();
    }

    // Calling

    @Test
    void theServiceGetsTheTokenAndNotTheCookies() {
        browser.logIn();

        browser.get(WALLET);

        wallet.verify(
                1,
                getRequestedFor(urlEqualTo("/v1/wallets/me"))
                        .withHeader("Authorization", bearer(keycloak.latestAccessToken()))
                        .withoutHeader("Cookie"));
    }

    @Test
    void aStaffSessionReachesItsPathsAndACustomersDoesnt() {
        browser.logIn();
        browser.get(WALLET);

        HttpResponse<String> refused = browser.post(SETTLE);
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).contains("ACCESS_DENIED");

        keycloak.role = "ops";
        TestBrowser ops = new TestBrowser(port);
        ops.logIn();
        ops.get(WALLET);
        assertThat(ops.post(SETTLE).body()).isEqualTo("payment");
    }

    // Refreshing

    @Test
    void anExpiredTokenIsRefreshedWithoutTheBrowserNoticing() {
        keycloak.accessTokenSeconds = 30;
        browser.logIn();
        String first = keycloak.latestAccessToken();
        String session = browser.cookies.get(TestBrowser.SESSION);
        keycloak.accessTokenSeconds = 300;

        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);

        assertThat(keycloak.accessTokens).hasSize(2);
        assertThat(keycloak.latestAccessToken()).isNotEqualTo(first);
        assertThat(browser.cookies.get(TestBrowser.SESSION)).isEqualTo(session);
        wallet.verify(
                2,
                getRequestedFor(urlEqualTo("/v1/wallets/me"))
                        .withHeader("Authorization", bearer(keycloak.latestAccessToken())));
    }

    @Test
    void whenKeycloakRefusesToRefreshTheSessionEnds() {
        keycloak.accessTokenSeconds = 30;
        browser.logIn();
        keycloak.refresh = StandInKeycloak.Refresh.REFUSED;

        HttpResponse<String> ended = browser.get(WALLET);
        assertThat(ended.statusCode()).isEqualTo(401);
        assertThat(ended.body()).contains("UNAUTHENTICATED");

        // For good: it doesn't come back if Keycloak would refresh again.
        keycloak.refresh = StandInKeycloak.Refresh.WORKS;
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(401);
        assertNoServiceWasCalled();
    }

    @Test
    void whenKeycloakIsBrokenTheSessionSurvives() {
        keycloak.accessTokenSeconds = 30;
        browser.logIn();
        keycloak.refresh = StandInKeycloak.Refresh.BREAKS;

        HttpResponse<String> unavailable = browser.get(WALLET);
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.headers().firstValue("Retry-After")).isPresent();
        assertNoServiceWasCalled();

        keycloak.refresh = StandInKeycloak.Refresh.WORKS;
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
    }

    // Logging out

    @Test
    void anHourAfterThePasswordTheLoginEndsHoweverActive() {
        keycloak.passwordEnteredAgo = Duration.ofMinutes(59);
        browser.logIn();
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);

        TestBrowser tooLong = new TestBrowser(port);
        keycloak.passwordEnteredAgo = Duration.ofMinutes(61);
        tooLong.logIn();
        assertThat(tooLong.get(WALLET).statusCode()).isEqualTo(401);
        assertThat(keycloak.loggedOut).hasSize(1);

        // Entering the password again starts a new hour.
        keycloak.passwordEnteredAgo = Duration.ZERO;
        tooLong.logIn();
        assertThat(tooLong.get(WALLET).statusCode()).isEqualTo(200);
    }

    @Test
    void logoutEndsTheSessionTheCookieAndKeycloaksSession() {
        browser.logIn();
        browser.get(WALLET);
        String session = browser.cookies.get(TestBrowser.SESSION);

        assertThat(browser.post("/logout").statusCode()).isEqualTo(204);

        assertThat(browser.cookies).doesNotContainKey(TestBrowser.SESSION);
        assertThat(keycloak.loggedOut).hasSize(1).doesNotContainNull();
        browser.cookies.put(TestBrowser.SESSION, session);
        assertThat(browser.get(WALLET).statusCode()).isEqualTo(401);
    }

    @Test
    void loggingOutOnOneDeviceLeavesTheOtherLoggedIn() {
        TestBrowser phone = new TestBrowser(port);
        browser.logIn();
        phone.logIn();
        browser.get(WALLET);

        browser.post("/logout");

        assertThat(browser.get(WALLET).statusCode()).isEqualTo(401);
        assertThat(phone.get(WALLET).statusCode()).isEqualTo(200);
    }

    // CSRF

    @Test
    void aWriteNeedsTheCsrfTokenInTheHeader() {
        browser.logIn();
        browser.get(WALLET);

        assertThat(browser.forgedPost(TRANSFERS).statusCode()).isEqualTo(403);
        assertThat(browser.post(TRANSFERS, "guessed").statusCode()).isEqualTo(403);
        wallet.verify(0, postRequestedFor(urlEqualTo("/v1/transfers")));

        assertThat(browser.post(TRANSFERS).body()).isEqualTo("wallet");
    }

    @Test
    void anotherSiteCantLogSomeoneOut() {
        browser.logIn();

        assertThat(browser.forgedPost("/logout").statusCode()).isEqualTo(403);

        assertThat(browser.get(WALLET).statusCode()).isEqualTo(200);
    }

    @Test
    void afterTheSessionExpiredAWriteIsA401SoTheAppKnowsToLogInAgain() {
        browser.logIn();
        browser.get(WALLET);
        browser.cookies.remove(TestBrowser.SESSION);

        assertThat(browser.post(TRANSFERS).statusCode()).isEqualTo(401);
    }

    private static StringValuePattern bearer(String token) {
        return equalTo("Bearer " + token);
    }

    private static String sessionCookieOf(HttpResponse<String> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith(TestBrowser.SESSION + "="))
                .findFirst()
                .orElseThrow();
    }
}
