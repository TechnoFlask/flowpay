package io.github.technoflask.flowpay.gateway.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;

/** One browser session and a clock the test moves. */
class IdleLoginTest {

    private static final String WALLET = "/api/v1/wallets/me";
    private static final String EVENTS = "/api/v1/events";

    private Instant now = Instant.parse("2026-01-01T10:00:00Z");
    private final Clock clock = ((InstantSource) () -> now).withZone(ZoneOffset.UTC);

    private final MockHttpSession session = new MockHttpSession();
    private final IdleLogin filter =
            new IdleLogin(Duration.ofMinutes(10), clock, new SecurityContextLogoutHandler());

    @BeforeEach
    void loggedIn() {
        SecurityContextHolder.getContext()
                .setAuthentication(new TestingAuthenticationToken("casey", null));
    }

    @AfterEach
    void forgetTheUser() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tenIdleMinutesAreAllowedAndNoMore() throws Exception {
        request(WALLET);
        pass(Duration.ofMinutes(10));
        request(WALLET);
        assertThat(isLoggedIn()).isTrue();

        pass(Duration.ofMinutes(10).plusSeconds(1));
        request(WALLET);
        assertThat(isLoggedIn()).isFalse();
    }

    @Test
    void someoneWhoKeepsUsingItStaysLoggedIn() throws Exception {
        for (int i = 0; i < 5; i++) {
            request(WALLET);
            pass(Duration.ofMinutes(9));
        }

        assertThat(isLoggedIn()).isTrue();
    }

    @Test
    void anOpenTabThatOnlyReconnectsToTheStreamIsLoggedOut() throws Exception {
        request(WALLET);
        pass(Duration.ofMinutes(5));
        request(EVENTS);
        pass(Duration.ofMinutes(5));
        request(EVENTS);
        assertThat(isLoggedIn()).isTrue();

        pass(Duration.ofMinutes(5));
        request(EVENTS);
        assertThat(isLoggedIn()).isFalse();
    }

    @Test
    void whatTheWebAppLoadsByItselfDoesNotKeepSomeoneLoggedIn() throws Exception {
        request(WALLET);
        pass(Duration.ofMinutes(6));
        requestInBackground(WALLET);
        assertThat(isLoggedIn()).isTrue();

        pass(Duration.ofMinutes(6));
        requestInBackground(WALLET);
        assertThat(isLoggedIn()).isFalse();
    }

    /** Or a login whose first request is the stream would never be idle. */
    @Test
    void theClockStartsWithTheFirstRequestEvenTheStreams() throws Exception {
        request(EVENTS);
        pass(Duration.ofMinutes(11));

        request(EVENTS);

        assertThat(isLoggedIn()).isFalse();
    }

    private void request(String path) throws Exception {
        send(new MockHttpServletRequest("GET", path));
    }

    private void requestInBackground(String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.addHeader("X-Background", "true");
        send(request);
    }

    private void send(MockHttpServletRequest request) throws Exception {
        request.setSession(session);
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
    }

    private void pass(Duration time) {
        now = now.plus(time);
    }

    private boolean isLoggedIn() {
        return !session.isInvalid()
                && SecurityContextHolder.getContext().getAuthentication() != null;
    }
}
