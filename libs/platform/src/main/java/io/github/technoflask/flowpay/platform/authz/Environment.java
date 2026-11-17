package io.github.technoflask.flowpay.platform.authz;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The circumstances of a request. Policies read the time from here, never from a clock (ADR-0010).
 *
 * @param clientIp the caller's address as the service sees it, or {@code null} outside an HTTP
 *     request
 */
public record Environment(Instant now, @Nullable String clientIp) {

    public Environment {
        Objects.requireNonNull(now, "now");
    }
}
