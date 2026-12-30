package io.github.technoflask.flowpay.gateway.login;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Who is logged in, as the browser may know it. Never a token.
 *
 * @param displayName null if Keycloak has no name for them
 * @param roles the staff roles they hold; a Customer has none
 * @param loginEndsAt when they must enter the password again, however active they are
 */
record Me(
        String customerId, @Nullable String displayName, List<String> roles, Instant loginEndsAt) {}
